fn main() {
    println!("cargo:rerun-if-changed=schemas/dbear.capnp");

    if std::process::Command::new("capnp")
        .arg("--version")
        .output()
        .is_ok()
    {
        capnpc::CompilerCommand::new()
            .src_prefix("schemas")
            .file("schemas/dbear.capnp")
            .run()
            .expect("Failed to compile Cap'n Proto schema");
    } else {
        println!("cargo:warning=capnp compiler not found, skipping schema compilation");
        println!("cargo:warning=Install capnproto: apt install capnproto (Debian/Ubuntu)");
        println!("cargo:warning=Or: brew install capnp (macOS)");
    }
}
