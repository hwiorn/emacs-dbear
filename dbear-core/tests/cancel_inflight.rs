use std::env;
use std::sync::Arc;
use tokio::time::{sleep, Duration};

use dbear_core::ipc::thrift_bridge::ThriftBridgeManager;

#[tokio::test]
#[ignore]
async fn cancel_inflight_query() {
    let jar_path = match env::var("DBEAR_JDBC_JAR") {
        Ok(value) => value,
        Err(_) => return,
    };
    let driver_path = match env::var("DBEAR_DRIVER_PATH") {
        Ok(value) => value,
        Err(_) => return,
    };
    let driver = match env::var("DBEAR_TEST_DRIVER") {
        Ok(value) => value,
        Err(_) => return,
    };
    let url = match env::var("DBEAR_TEST_JDBC_URL") {
        Ok(value) => value,
        Err(_) => return,
    };
    let sql = match env::var("DBEAR_TEST_CANCEL_SQL") {
        Ok(value) => value,
        Err(_) => return,
    };
    let user = env::var("DBEAR_TEST_USER").ok();
    let password = env::var("DBEAR_TEST_PASSWORD").ok();

    let mut manager = ThriftBridgeManager::new(jar_path, driver_path);
    if let Ok(plugin_path) = env::var("DBEAR_PLUGIN_PATH") {
        if !plugin_path.is_empty() {
            manager = manager.with_plugin_path(plugin_path);
        }
    }
    let bridge = Arc::new(manager);
    let connection_id = "cancel-test";

    let _info = bridge
        .connect_with_url(
            connection_id,
            &driver,
            &url,
            user.as_deref(),
            password.as_deref(),
            Default::default(),
        )
        .await
        .expect("connect failed");

    let query_bridge = Arc::clone(&bridge);
    let query_task = tokio::spawn(async move {
        query_bridge
            .execute_query(connection_id, &sql, vec![], 1000, None)
            .await
    });

    sleep(Duration::from_secs(1)).await;
    let result = tokio::time::timeout(Duration::from_secs(15), async {
        bridge
            .cancel_query(connection_id)
            .await
            .expect("cancel_query RPC failed");
        query_task.await.expect("join failed")
    })
    .await
    .expect("cancel_query and cancelled query did not terminate within deadline");
    let err = result.expect_err("expected cancelled query to return an error");
    let sql_state_is_cancelled = err
        .downcast_ref::<dbear_core::ipc::thrift_bridge::BridgeError>()
        .and_then(|e| e.sql_state.as_deref())
        == Some("57014");
    let msg = err.to_string().to_lowercase();
    assert!(
        sql_state_is_cancelled
            || msg.contains("cancel")
            || msg.contains("interrupt")
            || msg.contains("57014")
            || msg.contains("aborted"),
        "expected cancellation error (SQLSTATE 57014 or cancel message), got: {}",
        err
    );

    let _ = tokio::time::timeout(Duration::from_secs(10), bridge.disconnect(connection_id)).await;
}
