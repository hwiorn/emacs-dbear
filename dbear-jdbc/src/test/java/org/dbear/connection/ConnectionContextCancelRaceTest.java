package org.dbear.connection;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class ConnectionContextCancelRaceTest {

    private static Statement fakeStatement(AtomicBoolean inExecute, AtomicBoolean cancelledDuringExecute, AtomicInteger cancelCalls) {
        return (Statement) Proxy.newProxyInstance(
            Statement.class.getClassLoader(),
            new Class<?>[]{Statement.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "isClosed" -> false;
                case "cancel" -> {
                    cancelCalls.incrementAndGet();
                    if (inExecute.get()) {
                        cancelledDuringExecute.set(true);
                    }
                    yield null;
                }
                case "close" -> null;
                default -> null;
            }
        );
    }

    @Test
    void testCancelBeforeRegisterPreventsExecute() throws Exception {
        ConnectionContext ctx = new ConnectionContext("c1", null, null, "localhost", 5432, "db", "user");
        AtomicBoolean inExecute = new AtomicBoolean(false);
        AtomicBoolean cancelledDuringExecute = new AtomicBoolean(false);
        AtomicInteger cancelCalls = new AtomicInteger(0);
        Statement stmt = fakeStatement(inExecute, cancelledDuringExecute, cancelCalls);

        ConnectionContext.ExecutionToken token = ctx.beginQueryExecution();
        try {
            // Cancel arrives before Statement is registered.
            Thread canceller = new Thread(() -> {
                try {
                    assertTrue(ctx.cancelActiveStatements());
                } catch (SQLException e) {
                    fail(e);
                }
            });
            canceller.start();
            // Wait briefly for cancel flag to be set.
            long deadline = System.currentTimeMillis() + 1000;
            while (!token.isCancelled() && System.currentTimeMillis() < deadline) {
                Thread.sleep(5);
            }
            SQLException ex = assertThrows(SQLException.class,
                () -> ctx.registerStatementOrThrowCancelled(token, stmt));
            assertEquals("57014", ex.getSQLState());
            ctx.endQueryExecution(token);
            canceller.join(2000);
            assertFalse(canceller.isAlive());
        } finally {
            ctx.endQueryExecution(token);
        }
    }

    @Test
    void testCancelDuringDelayedExecuteEntry() throws Exception {
        ConnectionContext ctx = new ConnectionContext("c2", null, null, "localhost", 5432, "db", "user");
        AtomicBoolean inExecute = new AtomicBoolean(false);
        AtomicBoolean cancelledDuringExecute = new AtomicBoolean(false);
        AtomicInteger cancelCalls = new AtomicInteger(0);
        Statement stmt = fakeStatement(inExecute, cancelledDuringExecute, cancelCalls);

        ConnectionContext.ExecutionToken token = ctx.beginQueryExecution();
        ctx.registerStatementOrThrowCancelled(token, stmt);

        // Cancel arrives right after registration while execute thread is delayed for 300ms
        // (longer than any retry window). enterExecuteOrThrowCancelled must still reject with 57014.
        assertTrue(ctx.cancelActiveStatements());
        Thread.sleep(300);

        SQLException ex = assertThrows(SQLException.class, () -> ctx.enterExecuteOrThrowCancelled(token));
        assertEquals("57014", ex.getSQLState());
        assertEquals(ConnectionContext.ExecutionToken.ExecState.CANCELLED_BEFORE_EXEC, token.execState());
        ctx.endQueryExecution(token);
    }

    @Test
    void testCancelFailurePropagatesException() throws Exception {
        ConnectionContext ctx = new ConnectionContext("c3", null, null, "localhost", 5432, "db", "user");
        Statement failingStmt = (Statement) Proxy.newProxyInstance(
            Statement.class.getClassLoader(),
            new Class<?>[]{Statement.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "isClosed" -> false;
                case "cancel" -> throw new SQLException("Driver cancel unsupported", "0A000");
                case "close" -> null;
                default -> null;
            }
        );

        ConnectionContext.ExecutionToken token = ctx.beginQueryExecution();
        try {
            ctx.registerStatementOrThrowCancelled(token, failingStmt);
            ctx.enterExecuteOrThrowCancelled(token);
            SQLException ex = assertThrows(SQLException.class, ctx::cancelActiveStatements);
            assertEquals("0A000", ex.getSQLState());
        } finally {
            ctx.endQueryExecution(token);
        }
    }
}
