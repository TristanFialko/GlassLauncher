//! Summary statistics for benchmark samples (port of `Get-Stats` from the retired bench-lib.ps1).

/// Distribution summary. `n`, the quartiles and `all_identical` drive the comparison verdicts.
#[derive(Debug, Clone, PartialEq)]
pub struct Stats {
    pub n: usize,
    pub median: f64,
    pub p95: f64,
    pub q1: f64,
    pub q3: f64,
    pub iqr: f64,
    pub min: f64,
    pub max: f64,
    pub distinct_values: usize,
    /// Three or more samples that are all equal: a sign of a stale or broken measurement, never a result.
    pub all_identical: bool,
    pub samples: Vec<f64>,
}

/// Linear interpolation between closest ranks. `sorted` must be non-empty and ascending.
fn quantile(sorted: &[f64], f: f64) -> f64 {
    let pos = (sorted.len() - 1) as f64 * f;
    let lo = pos.floor();
    let hi = pos.ceil();
    sorted[lo as usize] + (sorted[hi as usize] - sorted[lo as usize]) * (pos - lo)
}

/// Statistics of `values`, or `None` when there are no samples.
pub fn stats(values: &[f64]) -> Option<Stats> {
    if values.is_empty() {
        return None;
    }
    let mut sorted = values.to_vec();
    sorted.sort_by(|a, b| a.total_cmp(b));
    let n = sorted.len();
    let mut unique = sorted.clone();
    unique.dedup();
    let q1 = quantile(&sorted, 0.25);
    let q3 = quantile(&sorted, 0.75);
    Some(Stats {
        n,
        median: quantile(&sorted, 0.5),
        p95: quantile(&sorted, 0.95),
        q1,
        q3,
        iqr: q3 - q1,
        min: sorted[0],
        max: sorted[n - 1],
        distinct_values: unique.len(),
        all_identical: n >= 3 && unique.len() == 1,
        samples: values.to_vec(),
    })
}

/// Rounds to the nearest value, with exact midpoints going to the even digit.
/// This matches the PowerShell/.NET `[math]::Round` behavior used by the original harness.
pub fn round_to(x: f64, decimals: i32) -> f64 {
    let m = 10f64.powi(decimals);
    (x * m).round_ties_even() / m
}

#[cfg(test)]
mod tests {
    use super::round_to;

    #[test]
    fn round_to_matches_dotnet_midpoint_rule() {
        assert_eq!(round_to(1.25, 1), 1.2);
        assert_eq!(round_to(1.35, 1), 1.4);
        assert_eq!(round_to(-1.25, 1), -1.2);
        assert_eq!(round_to(1.2345, 3), 1.234);
    }
}
