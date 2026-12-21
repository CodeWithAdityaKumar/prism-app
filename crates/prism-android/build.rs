fn main() {
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("android") {
        let out_dir = std::path::PathBuf::from(std::env::var("OUT_DIR").unwrap());
        let libpthread = out_dir.join("libpthread.a");
        // Android Bionic includes pthreads in libc.so; unrar_sys emits -lpthread unconditionally.
        std::fs::write(&libpthread, b"!<arch>\n").expect("write stub libpthread.a");
        println!("cargo:rustc-link-search=native={}", out_dir.display());
        println!("cargo:rustc-link-lib=c++_shared");
    }
}
