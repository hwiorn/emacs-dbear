mod emacs;
mod ipc;
mod config;
mod driver;

mod dbear_capnp {
    include!(concat!(env!("OUT_DIR"), "/dbear_capnp.rs"));
}

use anyhow::Result;
use tracing::Level;
use tracing_subscriber::FmtSubscriber;

#[tokio::main]
async fn main() -> Result<()> {
    let subscriber = FmtSubscriber::builder()
        .with_max_level(Level::INFO)
        .with_writer(std::io::stderr)
        .finish();
    tracing::subscriber::set_global_default(subscriber)?;

    emacs::msgpack::run_message_loop().await
}
