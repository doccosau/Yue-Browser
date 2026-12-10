use std::env;
use std::fs;
use std::path::Path;
use yue_core::adblock_engine;

/// Host build utility: merges one or more ABP/uBO/Hosts filter files into a pre-compiled
/// binary snapshot (`assets/shields.dat`) for < 15 ms cold start on Android.
fn main() {
    let args: Vec<String> = env::args().collect();
    if args.len() < 3 {
        eprintln!("Usage: compile_shields <output.dat> <input1.txt> [input2.txt ...]");
        std::process::exit(2);
    }
    let out_path = &args[1];
    let mut combined = String::new();
    for inp in &args[2..] {
        let p = Path::new(inp);
        if p.is_file() {
            match fs::read_to_string(p) {
                Ok(txt) => {
                    combined.push_str(&txt);
                    combined.push('\n');
                }
                Err(e) => {
                    eprintln!("Warning: skipping {inp}: {e}");
                }
            }
        }
    }
    let count = adblock_engine::compile_and_load_filter_sets(&combined, "");
    let snap = adblock_engine::serialize_snapshot();
    if let Some(parent) = Path::new(out_path).parent() {
        let _ = fs::create_dir_all(parent);
    }
    fs::write(out_path, &snap).expect("Failed to write shields.dat");
    println!(
        "COMPILED_SHIELDS_SNAPSHOT: {} rules -> {} ({:.1} KiB)",
        count,
        out_path,
        snap.len() as f64 / 1024.0
    );
}
