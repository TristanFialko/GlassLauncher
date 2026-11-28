//! Pure parsers over `adb shell` text output (port of the retired tools/bench/bench-lib.ps1).
//!
//! Everything here is a function of text, so it is unit-tested against captured Android output without a device
//! (rust/glass-bench/tests/parse.rs, fixtures in tools/bench/fixtures/). No regex crate is used: the crate has no
//! dependencies, so each former regular expression is a small explicit scanner.

use crate::stats::{round_to, stats, Stats};
use std::collections::BTreeMap;

// ---------------------------------------------------------------------------------------------------------------
// text helpers
// ---------------------------------------------------------------------------------------------------------------

fn is_word(c: char) -> bool {
    c.is_ascii_alphanumeric() || c == '_'
}

/// Rest of the first line that starts with `key` at column 0 (the former `(?m)^key`).
fn anchored<'a>(text: &'a str, key: &str) -> Option<&'a str> {
    text.lines().find_map(|l| l.strip_prefix(key))
}

/// Rest of the first line that starts with `key` after optional leading whitespace (the former `(?m)^\s*key`).
fn indented<'a>(text: &'a str, key: &str) -> Option<&'a str> {
    text.lines().find_map(|l| l.trim_start().strip_prefix(key))
}

fn leading_digits(s: &str) -> Option<&str> {
    let end = s.find(|c: char| !c.is_ascii_digit()).unwrap_or(s.len());
    (end > 0).then(|| &s[..end])
}

/// Unsigned integer after optional whitespace (the former `\s*(\d+)`).
fn int_value(rest: &str) -> Option<i64> {
    leading_digits(rest.trim_start())?.parse().ok()
}

/// Optionally negative integer after optional whitespace (the former `\s*(-?\d+)`).
fn signed_value(rest: &str) -> Option<f64> {
    let t = rest.trim_start();
    let body = t.strip_prefix('-').unwrap_or(t);
    let v: f64 = leading_digits(body)?.parse().ok()?;
    Some(if t.starts_with('-') { -v } else { v })
}

/// Leading `[0-9.]+` as a number.
fn number_prefix(s: &str) -> Option<f64> {
    let end = s
        .find(|c: char| !(c.is_ascii_digit() || c == '.'))
        .unwrap_or(s.len());
    s[..end].parse().ok()
}

/// First whitespace-delimited token after optional whitespace (the former `\s*(\S+)`).
fn token(rest: &str) -> Option<String> {
    rest.split_whitespace().next().map(str::to_string)
}

/// Trimmed remainder, `None` when empty (the former `\s*(.+?)\s*$`).
fn trimmed(rest: &str) -> Option<String> {
    let t = rest.trim();
    (!t.is_empty()).then(|| t.to_string())
}

/// First occurrence of `key` that starts on a word boundary (the former `\bkey`): its index and the text after it.
fn find_word<'a>(line: &'a str, key: &str) -> Option<(usize, &'a str)> {
    line.match_indices(key)
        .find(|(i, _)| line[..*i].chars().next_back().is_none_or(|c| !is_word(c)))
        .map(|(i, _)| (i, &line[i + key.len()..]))
}

// ---------------------------------------------------------------------------------------------------------------
// am start -W
// ---------------------------------------------------------------------------------------------------------------

/// `am start -W` output: status, launch state, times, warnings. `total_ms` is `None` when not printed.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct AmStart {
    pub status: Option<String>,
    pub launch_state: Option<String>,
    pub total_ms: Option<f64>,
    pub wait_ms: Option<f64>,
    pub activity: Option<String>,
    pub warning: Option<String>,
    pub error: Option<String>,
}

pub fn parse_am_start(o: &str) -> AmStart {
    AmStart {
        status: anchored(o, "Status:").and_then(token),
        launch_state: anchored(o, "LaunchState:").and_then(token),
        total_ms: anchored(o, "TotalTime:").and_then(signed_value),
        wait_ms: anchored(o, "WaitTime:").and_then(signed_value),
        activity: anchored(o, "Activity:").and_then(token),
        warning: anchored(o, "Warning:").and_then(trimmed),
        error: anchored(o, "Error:").and_then(trimmed),
    }
}

/// Reasons a cold-start sample is rejected (empty = valid).
pub fn cold_rejections(a: &AmStart) -> Vec<String> {
    let mut why = Vec::new();
    if let Some(e) = &a.error {
        why.push(format!("error: {e}"));
    }
    if a.status.as_deref() != Some("ok") {
        why.push(format!("status={}", a.status.as_deref().unwrap_or("")));
    }
    if a.launch_state.as_deref() != Some("COLD") {
        why.push(format!(
            "LaunchState={} (not COLD; e.g. the system relaunched HOME itself after the force-stop)",
            a.launch_state.as_deref().unwrap_or("")
        ));
    }
    if a.total_ms.unwrap_or(0.0) <= 0.0 {
        why.push("no TotalTime".to_string());
    }
    why
}

/// Harness v4: `am start -n <glass>` while Glass's task is behind another app always prints "Warning: Activity not
/// started, its current task has been brought to the front". That IS the warm relaunch, so it is accepted; any other
/// warning (e.g. "delivered to currently running top-most instance": Glass was already in front) invalidates the
/// sample. An empty string means no warning.
pub fn is_warm_relaunch_warning(w: &str) -> bool {
    w.is_empty() || w.contains("current task has been brought to the front")
}

/// logcat `Displayed com.glasslauncher/.MainActivity: +1s193ms` -> 1193 (the last match wins), or `None`.
pub fn displayed_ms(log: &str, component: &str) -> Option<f64> {
    let key = format!("{component}:");
    let mut last = None;
    for (idx, _) in log.match_indices(&key) {
        if let Some(v) = parse_displayed(&log[idx + key.len()..]) {
            last = Some(v);
        }
    }
    last
}

/// `\s*\+(?:(\d+)s)?(\d+)ms` at the start of `s`.
fn parse_displayed(s: &str) -> Option<f64> {
    let t = s.trim_start().strip_prefix('+')?;
    let first = leading_digits(t)?;
    let after = &t[first.len()..];
    if let Some(r) = after.strip_prefix('s') {
        if let Some(ms) = leading_digits(r) {
            if r[ms.len()..].starts_with("ms") {
                return Some(first.parse::<f64>().ok()? * 1000.0 + ms.parse::<f64>().ok()?);
            }
        }
    }
    if after.starts_with("ms") {
        return first.parse().ok();
    }
    None
}

// ---------------------------------------------------------------------------------------------------------------
// dumpsys meminfo
// ---------------------------------------------------------------------------------------------------------------

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Meminfo {
    pub pss_kb: Option<i64>,
    pub source: Option<&'static str>,
    pub error: Option<String>,
}

/// `\d[\d,]*` at the start of `s`: the number (commas removed) and the text after it.
fn digits_with_commas(s: &str) -> Option<(i64, &str)> {
    if !s.starts_with(|c: char| c.is_ascii_digit()) {
        return None;
    }
    let end = s
        .find(|c: char| !(c.is_ascii_digit() || c == ','))
        .unwrap_or(s.len());
    let n = s[..end].replace(',', "").parse().ok()?;
    Some((n, &s[end..]))
}

/// Total PSS (KB) from `dumpsys meminfo <pid|pkg>`. Formats handled:
/// Android 8-14 main table row `TOTAL 98765 ...`, Android 8-11 App Summary `TOTAL: 98765 TOTAL SWAP PSS: ...`, and
/// Android 12+ App Summary `TOTAL PSS: 98765 TOTAL RSS: ...`. Digit grouping ("63,536") is tolerated.
pub fn parse_meminfo(o: &str) -> Meminfo {
    let mut r = Meminfo::default();
    if o.trim().is_empty() {
        r.error = Some("empty output".to_string());
        return r;
    }
    if o.contains("No process found") {
        r.error = Some("process not running".to_string());
        return r;
    }
    // (line prefix, source label, number must be followed by whitespace). Tried in this order over the whole text.
    let rules: [(&str, &'static str, bool); 3] = [
        ("TOTAL PSS:", "summary TOTAL PSS", false),
        ("TOTAL:", "summary TOTAL", false),
        ("TOTAL", "table TOTAL", true),
    ];
    for (prefix, source, table_row) in rules {
        for line in o.lines() {
            let Some(rest) = line.trim_start().strip_prefix(prefix) else {
                continue;
            };
            if table_row && !rest.starts_with(char::is_whitespace) {
                continue;
            }
            let Some((n, after)) = digits_with_commas(rest.trim_start()) else {
                continue;
            };
            if table_row && !after.is_empty() && !after.starts_with(char::is_whitespace) {
                continue;
            }
            r.pss_kb = Some(n);
            r.source = Some(source);
            return r;
        }
    }
    let first: Vec<&str> = o.lines().filter(|l| !l.trim().is_empty()).take(3).collect();
    r.error = Some(format!(
        "unrecognised meminfo format: {}",
        first.join(" | ")
    ));
    r
}

/// Sum of per-process values, or `None` if the list is empty or any value is missing.
pub fn sum_or_none(values: &[Option<f64>]) -> Option<f64> {
    if values.is_empty() {
        return None;
    }
    let mut sum = 0.0;
    for v in values {
        sum += (*v)?;
    }
    Some(sum)
}

// ---------------------------------------------------------------------------------------------------------------
// dumpsys gfxinfo
// ---------------------------------------------------------------------------------------------------------------

/// `dumpsys gfxinfo <pkg>` summary + HISTOGRAM.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Gfxinfo {
    pub frames: Option<i64>,
    pub janky: Option<i64>,
    pub janky_pct: Option<f64>,
    pub janky_legacy: Option<i64>,
    pub p50_ms: Option<i64>,
    pub p90_ms: Option<i64>,
    pub p95_ms: Option<i64>,
    pub p99_ms: Option<i64>,
    pub missed_vsync: Option<i64>,
    pub high_input_latency: Option<i64>,
    pub slow_ui_thread: Option<i64>,
    pub slow_bitmap_uploads: Option<i64>,
    pub slow_draw_commands: Option<i64>,
    pub frame_deadline_missed: Option<i64>,
    /// Bucket upper bound (ms) -> frame count.
    pub histogram: Option<BTreeMap<u32, u32>>,
    /// Seconds covered by these counters: Uptime - "Stats since" (same uptime clock).
    pub stats_window_s: Option<f64>,
}

/// `<digits>ms` (percentile lines).
fn ms_value(rest: &str) -> Option<i64> {
    let t = rest.trim_start();
    let d = leading_digits(t)?;
    t[d.len()..].starts_with("ms").then(|| d.parse().ok())?
}

pub fn parse_gfxinfo(o: &str) -> Gfxinfo {
    let mut r = Gfxinfo {
        frames: o
            .find("Total frames rendered:")
            .and_then(|i| int_value(&o[i + 22..])),
        ..Gfxinfo::default()
    };
    if let Some(rest) = anchored(o, "Janky frames:") {
        let t = rest.trim_start();
        if let Some(d) = leading_digits(t) {
            if let Some(p) = t[d.len()..].trim_start().strip_prefix('(') {
                let pct_end = p
                    .find(|c: char| !(c.is_ascii_digit() || c == '.'))
                    .unwrap_or(p.len());
                if p[pct_end..].starts_with("%)") {
                    r.janky = d.parse().ok();
                    r.janky_pct = p[..pct_end].parse().ok();
                }
            }
        }
    }
    r.janky_legacy = anchored(o, "Janky frames (legacy):").and_then(int_value);
    r.p50_ms = anchored(o, "50th percentile:").and_then(ms_value);
    r.p90_ms = anchored(o, "90th percentile:").and_then(ms_value);
    r.p95_ms = anchored(o, "95th percentile:").and_then(ms_value);
    r.p99_ms = anchored(o, "99th percentile:").and_then(ms_value);
    r.missed_vsync = anchored(o, "Number Missed Vsync:").and_then(int_value);
    r.high_input_latency = anchored(o, "Number High input latency:").and_then(int_value);
    r.slow_ui_thread = anchored(o, "Number Slow UI thread:").and_then(int_value);
    r.slow_bitmap_uploads = anchored(o, "Number Slow bitmap uploads:").and_then(int_value);
    r.slow_draw_commands = anchored(o, "Number Slow issue draw commands:").and_then(int_value);
    r.frame_deadline_missed = anchored(o, "Number Frame deadline missed:").and_then(int_value);
    if let Some(rest) = anchored(o, "HISTOGRAM:") {
        let mut h = BTreeMap::new();
        for tok in rest.split_whitespace() {
            if let Some((a, b)) = tok.split_once("ms=") {
                if let (Ok(k), Ok(v)) = (a.parse::<u32>(), b.parse::<u32>()) {
                    h.insert(k, v);
                }
            }
        }
        r.histogram = Some(h);
    }
    // v5: gfxinfo prints its top bucket (e.g. "4950ms") as every percentile of an EMPTY histogram; that is not a
    // measurement.
    if r.frames == Some(0) {
        r.p50_ms = None;
        r.p90_ms = None;
        r.p95_ms = None;
        r.p99_ms = None;
    }
    let uptime = anchored(o, "Uptime:").and_then(int_value);
    let since = anchored(o, "Stats since:").and_then(|rest| {
        let t = rest.trim_start();
        let d = leading_digits(t)?;
        t[d.len()..]
            .starts_with("ns")
            .then(|| d.parse::<f64>().ok())?
    });
    if let (Some(up), Some(since_ns)) = (uptime, since) {
        r.stats_window_s = Some(round_to((up as f64 * 1e6 - since_ns) / 1e9, 2));
    }
    r
}

#[derive(Debug, Clone, PartialEq)]
pub struct Percentile {
    pub ms: u32,
    pub bucket_from_ms: u32,
}

/// From a gfxinfo HISTOGRAM: frames slower than N vsync periods, and the bucket around a percentile (shows how coarse
/// gfxinfo's percentiles are, e.g. 4 ms steps above ~50 ms).
#[derive(Debug, Clone, PartialEq)]
pub struct HistogramSummary {
    pub frames: u64,
    pub p50: Option<Percentile>,
    pub p95: Option<Percentile>,
    /// (multiple of the vsync period, frames over it, percent of all frames) for 1..=4 periods; empty if no period.
    pub over_vsync: Vec<(u32, u64, f64)>,
}

impl HistogramSummary {
    /// Frames slower than `mult` vsync periods.
    pub fn over(&self, mult: u32) -> Option<u64> {
        self.over_vsync
            .iter()
            .find(|(m, _, _)| *m == mult)
            .map(|(_, n, _)| *n)
    }

    pub fn over_pct(&self, mult: u32) -> Option<f64> {
        self.over_vsync
            .iter()
            .find(|(m, _, _)| *m == mult)
            .map(|(_, _, p)| *p)
    }
}

fn histogram_percentile(hist: &BTreeMap<u32, u32>, total: u64, f: f64) -> Option<Percentile> {
    let target = (total as f64 * f).ceil() as u64;
    let mut acc = 0u64;
    let mut prev = 0u32;
    for (&k, &v) in hist {
        acc += u64::from(v);
        if acc >= target {
            return Some(Percentile {
                ms: k,
                bucket_from_ms: prev,
            });
        }
        prev = k;
    }
    None
}

pub fn histogram_summary(hist: &BTreeMap<u32, u32>, period_ms: f64) -> Option<HistogramSummary> {
    if hist.is_empty() {
        return None;
    }
    let total: u64 = hist.values().map(|&v| u64::from(v)).sum();
    if total == 0 {
        return Some(HistogramSummary {
            frames: 0,
            p50: None,
            p95: None,
            over_vsync: Vec::new(),
        });
    }
    let mut over_vsync = Vec::new();
    if period_ms > 0.0 {
        for mult in 1..=4u32 {
            let limit = period_ms * f64::from(mult);
            let over: u64 = hist
                .iter()
                .filter(|&(&k, _)| f64::from(k) > limit)
                .map(|(_, &v)| u64::from(v))
                .sum();
            over_vsync.push((mult, over, round_to(100.0 * over as f64 / total as f64, 1)));
        }
    }
    Some(HistogramSummary {
        frames: total,
        p50: histogram_percentile(hist, total, 0.5),
        p95: histogram_percentile(hist, total, 0.95),
        over_vsync,
    })
}

/// `dumpsys gfxinfo <pkg> framestats` PROFILEDATA: per-frame durations (ms) for rows with Flags == 0.
#[derive(Debug, Clone, PartialEq)]
pub struct Framestats {
    pub frames: usize,
    pub skipped_flagged: usize,
    pub duration_ms: Option<Stats>,
    pub min_vsync_gap_ms: Option<f64>,
}

pub fn parse_framestats(o: &str) -> Framestats {
    const MARK: &str = "---PROFILEDATA---";
    let positions: Vec<usize> = o.match_indices(MARK).map(|(i, _)| i).collect();
    // (flags, intended vsync, frame completed) of every parsed row
    let mut frames: Vec<(i64, i64, i64)> = Vec::new();
    for pair in positions.chunks(2) {
        let [start, end] = pair else { continue };
        let body = &o[start + MARK.len()..*end];
        let lines: Vec<&str> = body.lines().filter(|l| !l.trim().is_empty()).collect();
        if lines.len() < 2 {
            continue;
        }
        let hdr: Vec<&str> = lines[0].trim().trim_end_matches(',').split(',').collect();
        let idx = |name: &str| hdr.iter().position(|h| *h == name);
        let (Some(i_flags), Some(i_vsync), Some(i_done)) =
            (idx("Flags"), idx("IntendedVsync"), idx("FrameCompleted"))
        else {
            continue;
        };
        for l in &lines[1..] {
            let c: Vec<&str> = l.trim().trim_end_matches(',').split(',').collect();
            if c.len() <= i_done {
                continue;
            }
            if let (Ok(f), Ok(v), Ok(d)) =
                (c[i_flags].parse(), c[i_vsync].parse(), c[i_done].parse())
            {
                frames.push((f, v, d));
            }
        }
    }
    let ok: Vec<&(i64, i64, i64)> = frames.iter().filter(|(f, v, d)| *f == 0 && d > v).collect();
    let durs: Vec<f64> = ok.iter().map(|(_, v, d)| (*d - *v) as f64 / 1e6).collect();
    let mut vs: Vec<i64> = ok.iter().map(|(_, v, _)| *v).collect();
    vs.sort_unstable();
    vs.dedup();
    let gaps: Vec<f64> = vs.windows(2).map(|w| (w[1] - w[0]) as f64 / 1e6).collect();
    Framestats {
        frames: ok.len(),
        skipped_flagged: frames.len() - ok.len(),
        duration_ms: stats(&durs),
        min_vsync_gap_ms: gaps
            .iter()
            .copied()
            .reduce(f64::min)
            .map(|m| round_to(m, 3)),
    }
}

// ---------------------------------------------------------------------------------------------------------------
// display refresh rate
// ---------------------------------------------------------------------------------------------------------------

/// Display refresh rate (Hz) from `dumpsys display` and/or `dumpsys SurfaceFlinger`.
pub fn refresh_hz(display: &str, sf: &str) -> Option<f64> {
    // SurfaceFlinger: `refresh-rate : 50.000000 fps`
    for (i, _) in sf.match_indices("refresh-rate") {
        let rest = sf[i + 12..].trim_start();
        if let Some(r) = rest.strip_prefix(':') {
            if let Some(v) = number_prefix(r.trim_start()) {
                return Some(v);
            }
        }
    }
    // `mActiveSfDisplayMode=... fps=60.0` (first fps=/refreshRate= on the same line)
    if let Some(line) = display
        .lines()
        .find(|l| l.contains("mActiveSfDisplayMode="))
    {
        let after = &line[line.find("mActiveSfDisplayMode=").unwrap_or(0) + 21..];
        let hit = ["fps=", "refreshRate="]
            .iter()
            .filter_map(|k| after.find(k).map(|i| (i, k.len())))
            .min();
        if let Some((i, len)) = hit {
            if let Some(v) = number_prefix(&after[i + len..]) {
                return Some(v);
            }
        }
    }
    // `mActiveModeId=N` + `{id=N, width=W, height=H, fps=F`
    if let Some(id) = display
        .find("mActiveModeId=")
        .and_then(|i| leading_digits(&display[i + 14..]))
    {
        let key = format!("{{id={id}, width=");
        for (i, _) in display.match_indices(&key) {
            let r = &display[i + key.len()..];
            let Some(w) = leading_digits(r) else { continue };
            let Some(r) = r[w.len()..].strip_prefix(", height=") else {
                continue;
            };
            let Some(h) = leading_digits(r) else { continue };
            let Some(r) = r[h.len()..].strip_prefix(", fps=") else {
                continue;
            };
            if let Some(v) = number_prefix(r) {
                return Some(v);
            }
        }
    }
    // `renderFrameRate=` / `refreshRate=` (with `=` or `:`)
    for key in ["renderFrameRate", "refreshRate"] {
        for (i, _) in display.match_indices(key) {
            let rest = display[i + key.len()..].trim_start();
            if let Some(r) = rest.strip_prefix(['=', ':']) {
                if let Some(v) = number_prefix(r.trim_start()) {
                    return Some(v);
                }
            }
        }
    }
    display
        .find("fps=")
        .and_then(|i| number_prefix(&display[i + 4..]))
}

// ---------------------------------------------------------------------------------------------------------------
// dumpsys activity / window
// ---------------------------------------------------------------------------------------------------------------

fn strip_star(l: &str) -> &str {
    let t = l.trim_start();
    t.strip_prefix('*').unwrap_or(t).trim_start()
}

/// For a `* Hist #N:` line, the text after the colon. Android 12+ prints `Hist  #N:` (two spaces) so one or more
/// whitespace characters are accepted.
fn hist_rest(l: &str) -> Option<&str> {
    let t = strip_star(l).strip_prefix("Hist")?;
    let t2 = t.trim_start();
    if t2.len() == t.len() {
        return None;
    }
    let t3 = t2.strip_prefix('#')?;
    let d = leading_digits(t3)?;
    t3[d.len()..].strip_prefix(':')
}

fn is_header(l: &str) -> bool {
    let t = strip_star(l);
    hist_rest(l).is_some()
        || t.starts_with("Task{")
        || t.starts_with("TaskRecord{")
        || t.starts_with("Running activities")
}

/// Glass's ActivityRecord state from `dumpsys activity activities`.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct ActivityState {
    pub found: bool,
    /// RESUMED / PAUSED / STOPPING / STOPPED ...
    pub state: Option<String>,
    pub visible: Option<bool>,
    pub header: Option<String>,
}

/// Only the activity's own `* Hist #N: ActivityRecord{...}` entry is read, up to the next Hist/Task/"Running
/// activities" header. Android 11 also mentions the record in summary lines (`Activities=[ActivityRecord{...}]`,
/// `mResumedActivity: ActivityRecord{...}`); harness v2 started reading at those and stopped before the state line.
pub fn parse_activity_state(o: &str, component: &str) -> ActivityState {
    let mut r = ActivityState::default();
    let mut inside = false;
    for l in o.lines() {
        if inside && is_header(l) {
            break;
        }
        if !inside {
            if let Some(after) = hist_rest(l) {
                if after.trim_start().starts_with("ActivityRecord{") && l.contains(component) {
                    inside = true;
                    r.found = true;
                    r.header = Some(l.trim().to_string());
                }
            }
            continue;
        }
        if r.state.is_none() {
            if let Some((_, rest)) = find_word(l, "state=") {
                let s: String = rest
                    .chars()
                    .take_while(|c| c.is_ascii_uppercase() || *c == '_')
                    .collect();
                if !s.is_empty() {
                    r.state = Some(s);
                }
            }
        }
        if r.visible.is_none() {
            let hit = ["mVisibleRequested=", "visible=", "nowVisible="]
                .iter()
                .filter_map(|k| find_word(l, k))
                .min_by_key(|(i, _)| *i);
            if let Some((_, rest)) = hit {
                if rest.starts_with("true") {
                    r.visible = Some(true);
                } else if rest.starts_with("false") {
                    r.visible = Some(false);
                }
            }
        }
    }
    r
}

/// Package of an `ActivityRecord{... u0 pkg/act tN}` or `Window{... u0 pkg/act}` reference.
pub fn record_package(s: &str) -> Option<String> {
    for (i, _) in s.match_indices('u') {
        if s[..i].chars().next_back().is_some_and(is_word) {
            continue;
        }
        let t = &s[i + 1..];
        let Some(d) = leading_digits(t) else { continue };
        let after = &t[d.len()..];
        let rest = after.trim_start();
        if rest.len() == after.len() {
            continue;
        }
        let end = rest
            .find(|c: char| !(c.is_ascii_alphanumeric() || c == '_' || c == '.'))
            .unwrap_or(rest.len());
        if end > 0 && rest[end..].starts_with('/') {
            return Some(rest[..end].to_string());
        }
    }
    None
}

/// What is in front: the package for each source and a combined `package` (resumed activity, then focused app, then
/// focused window).
#[derive(Debug, Clone, Default, PartialEq)]
pub struct ForegroundInfo {
    pub resumed: Option<String>,
    pub focused_app: Option<String>,
    pub focused_window: Option<String>,
    pub package: Option<String>,
}

pub fn parse_foreground(activities: &str, windows: &str) -> ForegroundInfo {
    let resumed = indented(activities, "ResumedActivity:")
        .or_else(|| indented(activities, "mResumedActivity:"))
        .and_then(record_package);
    let focused_app = indented(windows, "mFocusedApp=").and_then(record_package);
    let focused_window = indented(windows, "mCurrentFocus=").and_then(record_package);
    let package = resumed
        .clone()
        .or_else(|| focused_app.clone())
        .or_else(|| focused_window.clone());
    ForegroundInfo {
        resumed,
        focused_app,
        focused_window,
        package,
    }
}

/// Component (`pkg/cls`) from `cmd package resolve-activity --brief ...`, or `None` when nothing resolves. The last
/// matching line wins.
pub fn resolved_component(o: &str) -> Option<String> {
    let mut found = None;
    for l in o.lines() {
        let t = l.trim();
        if let Some((a, b)) = t.split_once('/') {
            let ok_a = !a.is_empty()
                && a.chars()
                    .all(|ch| ch.is_ascii_alphanumeric() || ch == '_' || ch == '.');
            let ok_b = !b.is_empty()
                && b.chars()
                    .all(|ch| ch.is_ascii_alphanumeric() || ch == '_' || ch == '.' || ch == '$');
            if ok_a && ok_b {
                found = Some(t.to_string());
            }
        }
    }
    found
}

/// Result of [`glass_covered`].
#[derive(Debug, Clone, PartialEq)]
pub struct Covered {
    pub ok: bool,
    pub reason: Option<String>,
}

/// Glass counts as backgrounded when its own ActivityRecord is STOPPED and another package is in front. (v3 also
/// required the requested background package itself to be in front, which fails when that app trampolines to another
/// package even though Glass is genuinely stopped.)
pub fn glass_covered(fg: &ForegroundInfo, st: &ActivityState, pkg: &str) -> Covered {
    let no = |reason: String| Covered {
        ok: false,
        reason: Some(reason),
    };
    if !st.found {
        return no("Glass activity record not found in dumpsys activity activities".to_string());
    }
    let Some(state) = st.state.as_deref() else {
        return no(format!(
            "Glass activity record has no state= line ({})",
            st.header.as_deref().unwrap_or("")
        ));
    };
    let Some(front) = fg.package.as_deref() else {
        return no("no foreground package found (resumed activity / focused app / focused window all empty)".to_string());
    };
    if front == pkg {
        return no(format!("Glass is still in front (Glass state={state})"));
    }
    if state != "STOPPED" {
        let visible = match st.visible {
            Some(true) => "True",
            Some(false) => "False",
            None => "",
        };
        return no(format!(
            "{front} is in front but Glass is {state} (visible={visible}), not STOPPED"
        ));
    }
    Covered {
        ok: true,
        reason: None,
    }
}

// ---------------------------------------------------------------------------------------------------------------
// processes
// ---------------------------------------------------------------------------------------------------------------

/// A WebView renderer candidate from `ps -A -o PID,ARGS`.
#[derive(Debug, Clone, PartialEq)]
pub struct Renderer {
    pub pid: String,
    pub name: String,
}

/// PIDs of WebView renderer (sandboxed/privileged) processes. Device-wide: attribution to Glass is separate.
pub fn parse_renderer_pids(ps: &str) -> Vec<Renderer> {
    ps.lines()
        .filter_map(|l| {
            let t = l.trim_start();
            let pid = leading_digits(t)?;
            let after = &t[pid.len()..];
            let rest = after.trim_start();
            if rest.len() == after.len() {
                return None;
            }
            let name = rest.split_whitespace().next()?;
            let is_renderer =
                name.contains("sandboxed_process") || name.contains("privileged_process");
            is_renderer.then(|| Renderer {
                pid: pid.to_string(),
                name: name.to_string(),
            })
        })
        .collect()
}

/// utime+stime (clock ticks) from `/proc/<pid>/stat`; `None` if unreadable.
pub fn proc_ticks(stat: &str) -> Option<f64> {
    let s = stat.trim();
    let i = s.rfind(')')?;
    let fields: Vec<&str> = s.get(i + 2..)?.split(' ').collect();
    if fields.len() < 13 {
        return None;
    }
    Some(fields[11].parse::<f64>().ok()? + fields[12].parse::<f64>().ok()?)
}

/// `ServiceRecord{<hash> u<N> <pkg>/<service>}` line: the package that owns the record.
fn service_record_package(l: &str) -> Option<&str> {
    let t = l
        .trim_start()
        .strip_prefix('*')?
        .trim_start()
        .strip_prefix("ServiceRecord{")?;
    let mut it = t.split_whitespace();
    it.next()?;
    let user = it.next()?.strip_prefix('u')?;
    let comp = it.next()?;
    if user.is_empty() || !user.chars().all(|c| c.is_ascii_digit()) {
        return None;
    }
    let (pkg, _) = comp.split_once('/')?;
    (!pkg.is_empty()).then_some(pkg)
}

/// `app=ProcessRecord{<hash> <pid>:<name>/u0i9}` line: the pid.
fn app_process_pid(l: &str) -> Option<String> {
    let t = l.trim_start().strip_prefix("app=ProcessRecord{")?;
    let mut it = t.split_whitespace();
    it.next()?;
    let (pid, _) = it.next()?.split_once(':')?;
    (!pid.is_empty() && pid.chars().all(|c| c.is_ascii_digit())).then(|| pid.to_string())
}

/// PIDs of processes running services bound for a package, from `dumpsys activity services <pkg>`. WebView's renderer
/// is an external isolated service: its ServiceRecord is filed under the HOST app's package. `exclude` is the app's
/// own PID. v5: `dumpsys activity services <pkg>` prefix-matches (on the VIP7802 it also listed
/// com.glasslauncher.utilityhub), so with a non-empty `pkg` only `app=` lines inside ServiceRecords filed under
/// exactly `pkg/` count.
pub fn service_process_pids(services: &str, exclude: &str, pkg: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    let mut in_pkg = pkg.is_empty();
    for l in services.lines() {
        if !pkg.is_empty() {
            if let Some(owner) = service_record_package(l) {
                in_pkg = owner == pkg;
                continue;
            }
        }
        if in_pkg {
            if let Some(pid) = app_process_pid(l) {
                if pid != exclude && !out.contains(&pid) {
                    out.push(pid);
                }
            }
        }
    }
    out
}

/// Which renderer candidates belong to Glass.
#[derive(Debug, Clone, PartialEq)]
pub struct Selection {
    pub renderers: Vec<Renderer>,
    pub attribution: String,
    pub error: Option<String>,
}

/// Attribution from the services dump wins; with no attribution a single candidate is accepted but flagged; several
/// unattributed candidates are rejected because another app's WebView would be counted (v3 summed them all).
pub fn select_glass_renderers(candidates: &[Renderer], attributed_pids: &[String]) -> Selection {
    let attribution = |s: &str| s.to_string();
    if candidates.is_empty() {
        return Selection {
            renderers: Vec::new(),
            attribution: attribution("none running"),
            error: None,
        };
    }
    if !attributed_pids.is_empty() {
        let mine: Vec<Renderer> = candidates
            .iter()
            .filter(|c| attributed_pids.contains(&c.pid))
            .cloned()
            .collect();
        if !mine.is_empty() {
            return Selection {
                renderers: mine,
                attribution: attribution("dumpsys activity services"),
                error: None,
            };
        }
        // Glass's own service processes are known and none is a running renderer: the candidates are other apps'.
        return Selection {
            renderers: Vec::new(),
            attribution: attribution("none of Glass's"),
            error: None,
        };
    }
    if candidates.len() == 1 {
        return Selection {
            renderers: candidates.to_vec(),
            attribution: attribution(
                "single candidate (not confirmed by dumpsys activity services)",
            ),
            error: None,
        };
    }
    let names: Vec<String> = candidates
        .iter()
        .map(|c| format!("{} {}", c.pid, c.name))
        .collect();
    Selection {
        renderers: Vec::new(),
        attribution: attribution("ambiguous"),
        error: Some(format!(
            "{} WebView renderer processes running and none attributed to Glass by dumpsys activity services: {}",
            candidates.len(),
            names.join(", ")
        )),
    }
}

// ---------------------------------------------------------------------------------------------------------------
// build identity
// ---------------------------------------------------------------------------------------------------------------

/// Expected Glass theme from the device's local hour (dark 19:00-06:59).
pub fn expected_theme(hour: i32) -> &'static str {
    if !(7..19).contains(&hour) {
        "dark"
    } else {
        "light"
    }
}

/// Compilation filter of the base APK from `dumpsys package <pkg>` (verify, speed-profile, speed ...).
pub fn dexopt_status(o: &str) -> Option<String> {
    for (i, _) in o.match_indices("[status=") {
        let rest = &o[i + 8..];
        let end = rest
            .find(|c: char| !(c.is_ascii_alphanumeric() || c == '_' || c == '-'))
            .unwrap_or(rest.len());
        if end > 0 && rest[end..].starts_with(']') {
            return Some(rest[..end].to_string());
        }
    }
    None
}

/// Which build is installed. versionName is 1.5 in BOTH the baseline and Glass 2.0, so identity comes from
/// `dumpsys package` (`primaryCpuAbi` is null when the APK has no native library; every Rust-enabled 2.0 build ships
/// lib/<abi>/libglass.so), the signing certificate digest, the on-device APK hash, and RustCore's own log line.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct PackageIdentity {
    pub version_code: Option<i64>,
    pub version_name: Option<String>,
    pub primary_cpu_abi: Option<String>,
    pub signatures: Option<String>,
    pub apk_signing_version: Option<i64>,
    pub code_path: Option<String>,
    pub last_update_time: Option<String>,
}

pub fn parse_package_identity(o: &str) -> PackageIdentity {
    PackageIdentity {
        version_code: indented(o, "versionCode=").and_then(int_value),
        version_name: indented(o, "versionName=").and_then(token),
        primary_cpu_abi: indented(o, "primaryCpuAbi=")
            .and_then(token)
            .filter(|v| v != "null"),
        signatures: o.find("signatures:[").and_then(|i| {
            let rest = &o[i + 12..];
            rest.find(']').map(|end| rest[..end].to_string())
        }),
        apk_signing_version: indented(o, "apkSigningVersion=").and_then(int_value),
        code_path: indented(o, "codePath=").and_then(token),
        last_update_time: indented(o, "lastUpdateTime=").and_then(trimmed),
    }
}

/// RustCore's load line: `Rust core v0.1.0 (ok)` / `Rust core unavailable (<status>)`; the last one wins.
#[derive(Debug, Clone, PartialEq)]
pub struct RustCore {
    pub loaded: bool,
    pub version: Option<String>,
    pub status: String,
}

pub fn parse_rust_core_status(log: &str) -> Option<RustCore> {
    let mut last = None;
    for l in log.lines() {
        let Some(i) = l.find("Rust core ") else {
            continue;
        };
        let rest = &l[i + 10..];
        let tok_end = rest.find(' ').unwrap_or(rest.len());
        let tok = &rest[..tok_end];
        let version_ok = tok.strip_prefix('v').is_some_and(|v| {
            !v.is_empty() && v.chars().all(|c| is_word(c) || c == '.' || c == '-')
        });
        if tok != "unavailable" && !version_ok {
            continue;
        }
        let Some(inner) = rest[tok_end..].strip_prefix(" (") else {
            continue;
        };
        let inner = inner.trim_end();
        let Some(status) = inner.strip_suffix(')') else {
            continue;
        };
        let loaded = tok != "unavailable";
        last = Some(RustCore {
            loaded,
            version: loaded.then(|| tok[1..].to_string()),
            status: status.to_string(),
        });
    }
    last
}

/// First 64-hex-digit word in `sha256sum` output, lower case.
pub fn sha256_from_output(o: &str) -> Option<String> {
    o.split(|c: char| !is_word(c))
        .find(|w| w.len() == 64 && w.chars().all(|c| c.is_ascii_hexdigit()))
        .map(str::to_ascii_lowercase)
}

/// Plain-language build classification from the evidence above (never from versionName).
pub fn build_kind(identity: &PackageIdentity, rust: Option<&RustCore>) -> String {
    if let Some(r) = rust.filter(|r| r.loaded) {
        return format!(
            "glass2 (Rust core v{} loaded)",
            r.version.as_deref().unwrap_or("")
        );
    }
    if let Some(abi) = &identity.primary_cpu_abi {
        if let Some(r) = rust {
            return format!(
                "has a native library ({abi}) but Rust core unavailable: {}",
                r.status
            );
        }
        return format!(
            "has a native library ({abi}): Rust-enabled build (Rust core loads on first search, not exercised here)"
        );
    }
    "no native library: the 1.5 baseline or a -Pglass.rust=false build (NOT a Rust-enabled Glass 2.0 build)".to_string()
}

/// FrameLatencyProbe lines `GlassLatency: ui=<ui> key=22 ms=48.3 frame_ms=12.1` -> frame latency (ms) for that UI.
pub fn latency_samples(log: &str, ui: &str) -> Vec<f64> {
    let key = format!("ui={ui} key=");
    let mut out = Vec::new();
    for (i, _) in log.match_indices(&key) {
        let rest = &log[i + key.len()..];
        let Some(d) = leading_digits(rest) else {
            continue;
        };
        let Some(after) = rest[d.len()..].strip_prefix(" ms=") else {
            continue;
        };
        let end = after
            .find(|c: char| !(c.is_ascii_digit() || c == '.' || c == '-'))
            .unwrap_or(after.len());
        if let Some(v) = after[..end].parse::<f64>().ok().filter(|v| *v >= 0.0) {
            out.push(v);
        }
    }
    out
}
