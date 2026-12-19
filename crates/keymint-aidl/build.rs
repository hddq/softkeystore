//! Generates Rust for the vendored, frozen AIDL interfaces with the SDK's `aidl`
//! tool, then glues the per-type files into one module tree the way AOSP's
//! `aidl_rust_glue.py` does: each type is a module, and `crate::mangled`
//! re-exports every type under the mangled name the generated code refers to.

use std::collections::BTreeMap;
use std::env;
use std::fmt::Write;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;

/// (directory under third_party/aidl, frozen version)
const INTERFACES: &[(&str, u32)] = &[
    ("keymint-V5", 5),
    ("rkp-V3", 3),
    ("secureclock-V1", 1),
    ("sharedsecret-V1", 1),
];

/// Annotations whose generated code needs platform-only binder APIs (VINTF
/// stability marking, sensitive-parcel clearing). Neither changes the wire
/// format, and these binders are only called from inside keystore2's own
/// process, so they are stripped before generation.
const PLATFORM_ONLY_ANNOTATIONS: &[&str] = &["@SensitiveData", "@VintfStability"];

fn aidl_files(dir: &Path, out: &mut Vec<PathBuf>) {
    let mut entries: Vec<_> = fs::read_dir(dir).unwrap().map(|e| e.unwrap().path()).collect();
    entries.sort();
    for p in entries {
        if p.is_dir() {
            aidl_files(&p, out);
        } else if p.extension().is_some_and(|e| e == "aidl") {
            out.push(p);
        }
    }
}

#[derive(Default)]
struct Module {
    children: BTreeMap<String, Module>,
    file: Option<PathBuf>,
}

fn emit(m: &Module, path: &mut Vec<String>, src: &mut String, mangled: &mut String) {
    for (name, child) in &m.children {
        path.push(name.clone());
        if let Some(file) = &child.file {
            // A generated file is a whole module (it starts with inner attributes),
            // so mount it with #[path] rather than include!().
            writeln!(src, "#[path = {:?}]\npub mod {name};", file.display().to_string()).unwrap();
            writeln!(mangled, "    pub use super::{}::mangled::*;", path.join("::")).unwrap();
        } else {
            writeln!(src, "pub mod {name} {{").unwrap();
            emit(child, path, src, mangled);
            writeln!(src, "}}").unwrap();
        }
        path.pop();
    }
}

fn main() {
    let manifest = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap());
    let aidl_root = manifest.join("../../third_party/aidl");
    let out = PathBuf::from(env::var("OUT_DIR").unwrap());
    let aidl = env::var("AIDL").expect("AIDL must point at the SDK build-tools aidl binary");
    // The generated code and the binder macros it expands check these in the
    // calling crate, so mirror what the binder crate itself is built with.
    println!("cargo::rustc-cfg=android_ndk");
    println!("cargo::rustc-check-cfg=cfg(android_ndk)");
    println!("cargo::rustc-check-cfg=cfg(android_vndk)");
    println!("cargo::rustc-check-cfg=cfg(trusty)");
    println!("cargo:rerun-if-env-changed=AIDL");
    println!("cargo:rerun-if-changed={}", aidl_root.display());

    // Copy the sources without the platform-only annotations.
    let src_root = out.join("aidl-src");
    let _ = fs::remove_dir_all(&src_root);
    for (dir, _) in INTERFACES {
        let mut files = Vec::new();
        aidl_files(&aidl_root.join(dir), &mut files);
        for f in files {
            let dst = src_root.join(f.strip_prefix(&aidl_root).unwrap());
            fs::create_dir_all(dst.parent().unwrap()).unwrap();
            let mut text = fs::read_to_string(&f).unwrap();
            for a in PLATFORM_ONLY_ANNOTATIONS {
                text = text.replace(a, "");
            }
            fs::write(&dst, text).unwrap();
        }
    }

    let include_args: Vec<String> =
        INTERFACES.iter().map(|(dir, _)| format!("-I{}", src_root.join(dir).display())).collect();

    let mut root = Module::default();
    for (dir, version) in INTERFACES {
        let base = src_root.join(dir);
        let hash = fs::read_to_string(aidl_root.join(dir).join(".hash")).unwrap();
        let mut files = Vec::new();
        aidl_files(&base, &mut files);
        let gen_dir = out.join("gen").join(dir);
        let status = Command::new(&aidl)
            .arg("--lang=rust")
            .arg("--structured")
            .arg("--min_sdk_version=31")
            .arg(format!("--version={version}"))
            .arg(format!("--hash={}", hash.trim()))
            .args(&include_args)
            .arg("-o")
            .arg(&gen_dir)
            .args(&files)
            .status()
            .expect("failed to run aidl");
        assert!(status.success(), "aidl failed for {dir}");
        for f in &files {
            let rel = f.strip_prefix(&base).unwrap().with_extension("rs");
            let mut node = &mut root;
            for part in rel.with_extension("").iter() {
                node = node.children.entry(part.to_string_lossy().into_owned()).or_default();
            }
            node.file = Some(gen_dir.join(rel));
        }
    }

    let mut src = String::new();
    let mut mangled = String::from("pub(crate) mod mangled {\n");
    emit(&root, &mut Vec::new(), &mut src, &mut mangled);
    mangled.push_str("}\n");
    src.push_str(&mangled);
    fs::write(out.join("aidl.rs"), src).unwrap();
}
