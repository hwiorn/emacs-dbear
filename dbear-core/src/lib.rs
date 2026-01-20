//! DBear Core - IPC with Java, configuration storage, and Emacs module bindings.

pub mod emacs;
pub mod ipc;
pub mod flight;
pub mod config;
pub mod driver;

pub use config::ConfigStore;
pub use driver::DriverRegistry;
