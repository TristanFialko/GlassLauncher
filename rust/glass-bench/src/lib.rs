//! Host-side benchmark tooling for Glass Launcher (N7: Kotlin and Rust are the only executable languages).
//!
//! - [`stats`]: summary statistics (port of `Get-Stats`).
//! - [`parse`]: pure parsers over `adb shell` text output (port of the rest of the retired `bench-lib.ps1`).
//!
//! The device harness and the summary comparison are ported in later N7 batches; see `N7_PROGRESS.md`.

pub mod parse;
pub mod stats;
