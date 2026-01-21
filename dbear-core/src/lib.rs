pub mod emacs;
pub mod ipc;
pub mod config;
pub mod driver;

pub mod dbear_capnp {
    include!(concat!(env!("OUT_DIR"), "/dbear_capnp.rs"));
}

pub use config::ConfigStore;
pub use driver::DriverRegistry;
