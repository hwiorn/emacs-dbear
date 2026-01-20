package org.dbear.flight;

import org.apache.arrow.flight.*;
import org.apache.arrow.memory.BufferAllocator;
import org.apache.arrow.vector.*;
import org.apache.arrow.vector.types.pojo.*;
import org.apache.arrow.vector.types.FloatingPointPrecision;
import org.apache.arrow.vector.types.DateUnit;
import org.apache.arrow.vector.types.TimeUnit;
import org.dbear.connection.ConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;

public class DbearFlightProducer implements FlightProducer {
    private static final Logger log = LoggerFactory.getLogger(DbearFlightProducer.class);

    private final BufferAllocator allocator;
    private final ConnectionManager connectionManager;

    public DbearFlightProducer(BufferAllocator allocator, ConnectionManager connectionManager) {
        this.allocator = allocator;
        this.connectionManager = connectionManager;
    }

    @Override
    public void getStream(CallContext context, Ticket ticket, ServerStreamListener listener) {
        String connectionId = new String(ticket.getBytes());

        try {
            ResultSet rs = connectionManager.getCurrentResultSet(connectionId);
            if (rs == null) {
                listener.error(CallStatus.NOT_FOUND.withDescription("No active result set").toRuntimeException());
                return;
            }

            Schema schema = resultSetToArrowSchema(rs.getMetaData());
            try (VectorSchemaRoot root = VectorSchemaRoot.create(schema, allocator)) {
                listener.start(root);

                int batchSize = 10000;
                while (fillBatch(rs, root, batchSize) > 0) {
                    listener.putNext();
                    root.clear();
                }

                listener.completed();
            }
        } catch (Exception e) {
            log.error("Error streaming data", e);
            listener.error(CallStatus.INTERNAL.withDescription(e.getMessage()).toRuntimeException());
        }
    }

    @Override
    public void listFlights(CallContext context, Criteria criteria, StreamListener<FlightInfo> listener) {
        listener.onCompleted();
    }

    @Override
    public FlightInfo getFlightInfo(CallContext context, FlightDescriptor descriptor) {
        throw CallStatus.UNIMPLEMENTED.toRuntimeException();
    }

    @Override
    public Runnable acceptPut(CallContext context, FlightStream flightStream, StreamListener<PutResult> ackStream) {
        throw CallStatus.UNIMPLEMENTED.toRuntimeException();
    }

    @Override
    public void doAction(CallContext context, Action action, StreamListener<Result> listener) {
        listener.onCompleted();
    }

    @Override
    public void listActions(CallContext context, StreamListener<ActionType> listener) {
        listener.onCompleted();
    }

    private Schema resultSetToArrowSchema(ResultSetMetaData meta) throws SQLException {
        List<Field> fields = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            String name = meta.getColumnName(i);
            ArrowType type = sqlTypeToArrowType(meta.getColumnType(i));
            boolean nullable = meta.isNullable(i) != ResultSetMetaData.columnNoNulls;
            fields.add(new Field(name, new FieldType(nullable, type, null), null));
        }
        return new Schema(fields);
    }

    private ArrowType sqlTypeToArrowType(int sqlType) {
        return switch (sqlType) {
            case Types.INTEGER, Types.SMALLINT, Types.TINYINT -> new ArrowType.Int(32, true);
            case Types.BIGINT -> new ArrowType.Int(64, true);
            case Types.FLOAT, Types.REAL -> new ArrowType.FloatingPoint(FloatingPointPrecision.SINGLE);
            case Types.DOUBLE -> new ArrowType.FloatingPoint(FloatingPointPrecision.DOUBLE);
            case Types.BOOLEAN, Types.BIT -> new ArrowType.Bool();
            case Types.DATE -> new ArrowType.Date(DateUnit.DAY);
            case Types.TIMESTAMP -> new ArrowType.Timestamp(TimeUnit.MILLISECOND, null);
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> new ArrowType.Binary();
            default -> new ArrowType.Utf8();
        };
    }

    private int fillBatch(ResultSet rs, VectorSchemaRoot root, int batchSize) throws SQLException {
        int rowCount = 0;
        while (rowCount < batchSize && rs.next()) {
            for (int i = 0; i < root.getFieldVectors().size(); i++) {
                FieldVector vector = root.getFieldVectors().get(i);
                Object value = rs.getObject(i + 1);
                setVectorValue(vector, rowCount, value);
            }
            rowCount++;
        }
        root.setRowCount(rowCount);
        return rowCount;
    }

    private void setVectorValue(FieldVector vector, int index, Object value) {
        if (value == null) {
            return;
        }

        if (vector instanceof VarCharVector v) {
            v.setSafe(index, value.toString().getBytes());
        } else if (vector instanceof IntVector v) {
            v.setSafe(index, ((Number) value).intValue());
        } else if (vector instanceof BigIntVector v) {
            v.setSafe(index, ((Number) value).longValue());
        } else if (vector instanceof Float4Vector v) {
            v.setSafe(index, ((Number) value).floatValue());
        } else if (vector instanceof Float8Vector v) {
            v.setSafe(index, ((Number) value).doubleValue());
        } else if (vector instanceof BitVector v) {
            v.setSafe(index, (Boolean) value ? 1 : 0);
        }
    }
}
