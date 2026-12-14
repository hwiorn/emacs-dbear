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

    let bridge = Arc::new(ThriftBridgeManager::new(jar_path, driver_path));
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
    let _ = bridge.cancel_query(connection_id).await;

    let result = query_task.await.expect("join failed");
    assert!(result.is_err());

    let _ = bridge.disconnect(connection_id).await;
}
