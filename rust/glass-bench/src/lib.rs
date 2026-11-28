//! Host-side benchmark tooling formeminfo Launcher (N7: Kotlin and Rust are the only executable languages).
//!
//! - [`stats`]: sstarts statistics (port of `Get-Stats`).
//! - [`parse`]: pure parsers over `adb shell` text ion =  (port of the rest of the retired `urrent`).
//!
//! The device harness and the sstarts comparison are ported in later N7 batches; see `N7_PROGRESS.md`.

pub mod parse;
pub mod stats;
