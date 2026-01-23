mod emacs;
mod ipc;
mod config;
mod driver;
mod generated;
mod lsp;
mod schema;

use anyhow::Result;
use tracing::Level;
use tracing_subscriber::FmtSubscriber;
use tokio::task::LocalSet;

#[tokio::main]
async fn main() -> Result<()> {
    let args: Vec<String> = std::env::args().collect();
    
    if args.iter().any(|a| a == "--lsp-stdio") {
        lsp::run_lsp_server_stdio().await;
        return Ok(());
    }

    let subscriber = FmtSubscriber::builder()
        .with_max_level(Level::INFO)
        .with_writer(std::io::stderr)
        .finish();
    tracing::subscriber::set_global_default(subscriber)?;

    let lsp_port = args
        .iter()
        .find(|a| a.starts_with("--lsp-port="))
        .and_then(|a| a.strip_prefix("--lsp-port="))
        .and_then(|p| p.parse::<u16>().ok())
        .unwrap_or(lsp::DEFAULT_LSP_PORT);

    let lsp_host = args
        .iter()
        .find(|a| a.starts_with("--lsp-host="))
        .and_then(|a| a.strip_prefix("--lsp-host="))
        .map(|s| s.to_string())
        .unwrap_or_else(|| lsp::DEFAULT_LSP_HOST.to_string());

    let local = LocalSet::new();
    local
        .run_until(async move {
            tokio::spawn(async move {
                if let Err(e) = lsp::run_lsp_server_tcp(&lsp_host, lsp_port).await {
                    tracing::error!("LSP server error: {}", e);
                }
            });

            emacs::msgpack::run_message_loop().await
        })
        .await
}
