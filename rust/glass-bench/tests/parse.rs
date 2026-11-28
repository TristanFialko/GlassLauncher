//! Port of tools/bench/test-bench-lib.ps1 (retired in N7). Fixtures follow Android 11 (API 30) output, plus
//! Android 12+ variants where formats differ, plus REAL captures from the owner's VIP7802 (tools/bench/fixtures/).

use glass_bench::parse::*;
use glass_bench::stats::stats;

fn fx(name: &str) -> String {
    let p = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../tools/bench/fixtures/vip7802-android11")
        .join(name);
    std::fs::read_to_string(&p)
        .unwrap_or_else(|e| panic!("cannot read fixture {}: {e}", p.display()))
}

const GLASS_ACT: &str = "com.glasslauncher/.MainActivity";

// ---- am start -W ----

#[test]
fn am_start() {
    let cold = "Starting: Intent { cmp=com.glasslauncher/.MainActivity }\nStatus: ok\nLaunchState: COLD\n\
                Activity: com.glasslauncher/.MainActivity\nTotalTime: 1209\nWaitTime: 1214\nComplete\n";
    let front = "Starting: Intent { cmp=com.glasslauncher/.MainActivity }\n\
                 Warning: Activity not started, its current task has been brought to the front\n\
                 Status: ok\nLaunchState: HOT\nActivity: com.glasslauncher/.MainActivity\nTotalTime: 1193\n\
                 WaitTime: 4\nComplete\n";
    let a = parse_am_start(cold);
    assert_eq!(a.launch_state.as_deref(), Some("COLD"));
    assert_eq!(a.total_ms, Some(1209.0));
    assert_eq!(a.warning, None);
    let b = parse_am_start(front);
    assert_eq!(b.launch_state.as_deref(), Some("HOT"));
    assert_eq!(
        b.warning.as_deref(),
        Some("Activity not started, its current task has been brought to the front")
    );
    assert_eq!(parse_am_start("Status: ok").total_ms, None);
}

#[test]
fn displayed_ms_cases() {
    let c = GLASS_ACT;
    let one = "I ActivityTaskManager: Displayed com.glasslauncher/.MainActivity: +1s193ms";
    assert_eq!(displayed_ms(one, c), Some(1193.0));
    let two = "I ActivityTaskManager: Displayed com.glasslauncher/.MainActivity: +412ms\n\
               I ActivityTaskManager: Displayed com.glasslauncher/.MainActivity: +398ms";
    assert_eq!(displayed_ms(two, c), Some(398.0));
    assert_eq!(displayed_ms("nothing", c), None);
}

// ---- meminfo ----

const MEM11: &str = r#"Applications Memory Usage (in Kilobytes):
Uptime: 1234567 Realtime: 1234567

** MEMINFO in pid 4242 [com.glasslauncher] **
                   Pss  Private  Private  SwapPss     Heap     Heap     Heap
                 Total    Dirty    Clean    Dirty     Size    Alloc     Free
                ------   ------   ------   ------   ------   ------   ------
  Native Heap    21844    21780        0       12    28672    24113     4558
  Dalvik Heap     4517     4436        0       24     6145     3073     3072
        TOTAL    98765    61234    12000      120    34817    27186     7630

 App Summary
                       Pss(KB)
                        ------
           Java Heap:     5940
         Native Heap:    21780
               TOTAL:    98765       TOTAL SWAP PSS:      120
"#;

const MEM13: &str = r#"** MEMINFO in pid 4242 [com.glasslauncher] **
                   Pss  Private  Private  SwapPss      Rss     Heap     Heap     Heap
                 Total    Dirty    Clean    Dirty    Total     Size    Alloc     Free
        TOTAL    87654    50000    10000        0   150000    34817    27186     7630
 App Summary
                       Pss(KB)                        Rss(KB)
           TOTAL PSS:    87654            TOTAL RSS:   150000       TOTAL SWAP PSS:        0
"#;

#[test]
fn meminfo() {
    assert_eq!(parse_meminfo(MEM11).pss_kb, Some(98765));
    assert_eq!(parse_meminfo(MEM11).source, Some("summary TOTAL"));
    assert_eq!(parse_meminfo(MEM13).pss_kb, Some(87654));
    assert_eq!(parse_meminfo(MEM13).source, Some("summary TOTAL PSS"));
    let table_only = "** MEMINFO in pid 7 [x] **\r\n        TOTAL    55555    40000\r\n";
    assert_eq!(parse_meminfo(table_only).pss_kb, Some(55555));
    assert_eq!(parse_meminfo(table_only).source, Some("table TOTAL"));
    assert_eq!(
        parse_meminfo("No process found for: com.glasslauncher")
            .error
            .as_deref(),
        Some("process not running")
    );
    assert_eq!(parse_meminfo("   ").error.as_deref(), Some("empty output"));
    let garbage = parse_meminfo("Permission Denial: can't dump meminfo");
    assert!(garbage.error.unwrap().starts_with("unrecognised"));
    assert_eq!(
        parse_meminfo("               TOTAL PSS:    63,536            TOTAL RSS:   99,000").pss_kb,
        Some(63536)
    );
}

const REND_MEM: &str = r#"Applications Memory Usage (in Kilobytes):
Uptime: 5123456 Realtime: 5123456

** MEMINFO in pid 4958 [com.google.android.webview:sandboxed_process0:org.chromium.content.app.SandboxedProcessService0:0] **
                   Pss  Private  Private  SwapPss     Heap     Heap     Heap
                 Total    Dirty    Clean    Dirty     Size    Alloc     Free
                ------   ------   ------   ------   ------   ------   ------
  Native Heap    20112    20100        0        0    24576    21000     3576
        TOTAL    63536    41000     9000        0    24576    21000     3576

 App Summary
                       Pss(KB)
                        ------
           TOTAL PSS:    63536            TOTAL RSS:   112000      TOTAL SWAP PSS:        0
"#;

#[test]
fn renderer_meminfo_as_captured() {
    assert_eq!(parse_meminfo(REND_MEM).pss_kb, Some(63536));
}

// ---- gfxinfo ----

const GFX11: &str = "Applications Graphics Acceleration Info:\nUptime: 1234567 Realtime: 1234567\n\n\
** Graphics info for pid 4242 [com.glasslauncher] **\n\nStats since: 123456789000ns\nTotal frames rendered: 2100\n\
Janky frames: 2090 (99.52%)\n50th percentile: 61ms\n90th percentile: 73ms\n95th percentile: 77ms\n\
99th percentile: 89ms\nNumber Missed Vsync: 310\nNumber High input latency: 45\nNumber Slow UI thread: 520\n\
Number Slow bitmap uploads: 3\nNumber Slow issue draw commands: 1950\n\
HISTOGRAM: 5ms=0 6ms=0 7ms=0 8ms=0 9ms=0 10ms=5 11ms=5 12ms=0 13ms=0 14ms=0 15ms=0 16ms=0 17ms=0 18ms=0 19ms=0 \
20ms=0 21ms=0 22ms=0 23ms=0 24ms=0 25ms=0 26ms=0 27ms=0 28ms=0 29ms=0 30ms=0 31ms=0 32ms=0 34ms=0 36ms=0 38ms=0 \
40ms=0 42ms=0 44ms=0 46ms=0 48ms=0 53ms=200 57ms=800 61ms=300 65ms=300 69ms=200 73ms=200 77ms=70 81ms=10 85ms=5 \
89ms=5 93ms=0 4950ms=0\n";

#[test]
fn gfxinfo_and_histogram() {
    let g = parse_gfxinfo(GFX11);
    assert_eq!(g.frames, Some(2100));
    assert_eq!(g.janky, Some(2090));
    assert_eq!(g.janky_pct, Some(99.52));
    assert_eq!(g.p50_ms, Some(61));
    assert_eq!(g.p95_ms, Some(77));
    assert_eq!(g.slow_draw_commands, Some(1950));
    assert_eq!(g.frame_deadline_missed, None, "absent on Android 11");
    let hist = g.histogram.as_ref().unwrap();
    assert_eq!(hist.len(), 48);

    let h = histogram_summary(hist, 1000.0 / 60.0).unwrap();
    assert_eq!(h.frames, 2100);
    assert_eq!(h.p50.as_ref().unwrap().ms, 61);
    assert_eq!(h.p50.as_ref().unwrap().bucket_from_ms, 57);
    assert_eq!(h.p95.as_ref().unwrap().ms, 73);
    assert_eq!(h.p95.as_ref().unwrap().bucket_from_ms, 69);
    assert_eq!(h.over(1), Some(2090));
    assert_eq!(h.over(3), Some(2090));
    assert_eq!(h.over(4), Some(490));
    let h50 = histogram_summary(hist, 20.0).unwrap();
    assert_eq!(h50.over(2), Some(2090));
    assert_eq!(h50.over(3), Some(1090));

    let g13 = parse_gfxinfo(
        "Total frames rendered: 10\nJanky frames: 2 (20.00%)\nJanky frames (legacy): 3 (30.00%)\n\
         Number Frame deadline missed: 2\n50th percentile: 9ms",
    );
    assert_eq!(g13.janky_legacy, Some(3));
    assert_eq!(g13.frame_deadline_missed, Some(2));
    assert_eq!(g13.p50_ms, Some(9));
}

// ---- framestats ----

#[test]
fn framestats() {
    let fs = "---PROFILEDATA---\n\
Flags,IntendedVsync,Vsync,OldestInputEvent,NewestInputEvent,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,DequeueBufferDuration,QueueBufferDuration,GpuCompleted,\n\
0,1000000000,1000000000,0,0,0,0,0,0,0,0,0,0,1060000000,0,0,0,\n\
0,1050000000,1050000000,0,0,0,0,0,0,0,0,0,0,1112000000,0,0,0,\n\
1,1100000000,1100000000,0,0,0,0,0,0,0,0,0,0,1500000000,0,0,0,\n\
0,1116666666,1116666666,0,0,0,0,0,0,0,0,0,0,1180000000,0,0,0,\n\
---PROFILEDATA---\n";
    let f = parse_framestats(fs);
    assert_eq!(f.frames, 3);
    assert_eq!(f.skipped_flagged, 1);
    assert_eq!(f.duration_ms.as_ref().unwrap().median, 62.0);
    assert_eq!(f.min_vsync_gap_ms, Some(50.0));
    let fs13 =
        "---PROFILEDATA---\nFlags,FrameTimelineVsyncId,IntendedVsync,Vsync,FrameCompleted,\n\
                0,77,1000000000,1000000000,1016000000,\n---PROFILEDATA---\n";
    assert_eq!(
        parse_framestats(fs13).duration_ms.unwrap().median,
        16.0,
        "extra column"
    );
}

// ---- refresh rate ----

#[test]
fn refresh_rate() {
    assert_eq!(
        refresh_hz(
            "",
            "Display 0 HWC layers:\n refresh-rate              : 50.000000 fps"
        ),
        Some(50.0)
    );
    let modes =
        "{id=1, width=1920, height=1080, fps=60.0}, {id=2, width=1920, height=1080, fps=50.0}]";
    assert_eq!(
        refresh_hz(
            &format!("  mActiveModeId=1\n  mSupportedModes=[{modes}"),
            ""
        ),
        Some(60.0)
    );
    assert_eq!(
        refresh_hz(
            &format!("  mActiveModeId=2\n  mSupportedModes=[{modes}"),
            ""
        ),
        Some(50.0)
    );
    assert_eq!(refresh_hz("nothing", "nothing"), None);
}

// ---- activity state ----

const ACTS11: &str = r#"ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #0 (activities from top to bottom):

  Stack #12: type=standard mode=fullscreen
  isSleeping=false
  mBounds=Rect(0, 0 - 0, 0)
    * Task{a1 #12 visible=true type=standard mode=fullscreen translucent=false A=10101:com.google.android.youtube.tv U=0 StackId=12 sz=1}
      mResumeWithRemoteInputs=false
      affinity=10101:com.google.android.youtube.tv
      Activities=[ActivityRecord{1111 u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity t12}]
      * Hist #0: ActivityRecord{1111 u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity t12}
          packageName=com.google.android.youtube.tv processName=com.google.android.youtube.tv
          state=RESUMED stopped=false delayedResume=false finishing=false
          keysPaused=false inHistory=true setToSleep=false idle=false mStartingWindowState=STARTING_WINDOW_REMOVED
          visible=true sleeping=false idle=false
    Running activities (most recent first):
      Task{a1 #12 visible=true type=standard A=10101:com.google.android.youtube.tv U=0 StackId=12 sz=1}
        Run #0: ActivityRecord{1111 u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity t12}
    mResumedActivity: ActivityRecord{1111 u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity t12}

  Stack #5: type=home mode=fullscreen
    * Task{b2 #5 visible=false type=home mode=fullscreen translucent=false A=10050:com.glasslauncher U=0 StackId=5 sz=1}
      affinity=10050:com.glasslauncher
      intent={act=android.intent.action.MAIN cat=[android.intent.category.HOME] flg=0x10000100 cmp=com.glasslauncher/.MainActivity}
      Activities=[ActivityRecord{2222 u0 com.glasslauncher/.MainActivity t5}]
      * Hist #0: ActivityRecord{2222 u0 com.glasslauncher/.MainActivity t5}
          packageName=com.glasslauncher processName=com.glasslauncher
          launchedFromUid=1000 launchedFromPackage=android userId=0
          app=ProcessRecord{3333 4925:com.glasslauncher/u0a50}
          state=STOPPED stopped=true delayedResume=false finishing=false
          visible=false sleeping=false idle=true mStartingWindowState=STARTING_WINDOW_NOT_SHOWN
    Running activities (most recent first):
      Task{b2 #5 visible=false type=home A=10050:com.glasslauncher U=0 StackId=5 sz=1}
        Run #0: ActivityRecord{2222 u0 com.glasslauncher/.MainActivity t5}
    mLastPausedActivity: ActivityRecord{2222 u0 com.glasslauncher/.MainActivity t5}

 ResumedActivity: ActivityRecord{1111 u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity t12}
"#;

const YT_ACT: &str =
    "com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity";

#[test]
fn activity_state_android11() {
    // v2 regression: the record is referenced in summary lines before and after its own Hist entry.
    let s = parse_activity_state(ACTS11, GLASS_ACT);
    assert!(s.found);
    assert_eq!(s.state.as_deref(), Some("STOPPED"));
    assert_eq!(s.visible, Some(false));
    assert_eq!(
        s.header.as_deref(),
        Some("* Hist #0: ActivityRecord{2222 u0 com.glasslauncher/.MainActivity t5}")
    );
    assert_eq!(
        parse_activity_state(ACTS11, YT_ACT).state.as_deref(),
        Some("RESUMED")
    );
    let front = ACTS11.replace("state=STOPPED stopped=true", "state=RESUMED stopped=false");
    assert_eq!(
        parse_activity_state(&front, GLASS_ACT).state.as_deref(),
        Some("RESUMED")
    );
    let no_state = ACTS11.replace(
        "          state=STOPPED stopped=true delayedResume=false finishing=false\n",
        "",
    );
    let s = parse_activity_state(&no_state, GLASS_ACT);
    assert!(s.found);
    assert_eq!(s.state, None);
}

const ACTS: &str = r#"ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #0 (activities from top to bottom):
  * Task{a1 #12 visible=true type=standard A=10101:com.google.android.youtube.tv U=0 StackId=12 sz=1}
    * Hist #0: ActivityRecord{1111 u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity t12}
        state=RESUMED stopped=false delayedResume=false finishing=false
        mVisibleRequested=true mVisible=true
  * Task{b2 #3 visible=false type=home A=10050:com.glasslauncher U=0 StackId=3 sz=1}
    * Hist #0: ActivityRecord{2222 u0 com.glasslauncher/.MainActivity t3}
        state=STOPPED stopped=true delayedResume=false finishing=false
        mVisibleRequested=false mVisible=false
"#;

#[test]
fn activity_state_other_shapes() {
    let s = parse_activity_state(ACTS, GLASS_ACT);
    assert!(s.found);
    assert_eq!(s.state.as_deref(), Some("STOPPED"));
    assert_eq!(s.visible, Some(false));
    let paused = ACTS
        .replace("state=STOPPED stopped=true", "state=PAUSED stopped=false")
        .replace(
            "mVisibleRequested=false mVisible=false",
            "mVisibleRequested=true mVisible=true",
        );
    assert_eq!(
        parse_activity_state(&paused, GLASS_ACT).state.as_deref(),
        Some("PAUSED")
    );
    assert!(!parse_activity_state("nothing", GLASS_ACT).found);
    // Android 12+ prints `Hist  #0:` with two spaces
    let a12 = "  * Hist  #0: ActivityRecord{2 u0 com.glasslauncher/.MainActivity t5}\n      state=STOPPED stopped=true";
    assert_eq!(
        parse_activity_state(a12, GLASS_ACT).state.as_deref(),
        Some("STOPPED")
    );
}

// ---- foreground ----

const WIN11: &str = r#"WINDOW MANAGER WINDOWS (dumpsys window windows)
  Window #0 Window{aaa u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity}:
    mDisplayId=0 rootTaskId=12 mSession=Session{bbb 5000:u0a10101} mClient=android.os.BinderProxy@ccc
  mGlobalConfiguration={1.0 ?mcc?mnc [en_US] ldltr sw540dp w960dp h540dp 320dpi lrg long land television -touch qwerty/v/v dpad/v winConfig={ mBounds=Rect(0, 0 - 1920, 1080) }}
  mHasPermanentDpad=true
  mTopFocusedDisplayId=0
  mCurrentFocus=Window{aaa u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity}
  mFocusedApp=ActivityRecord{1111 u0 com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity t12}
"#;

#[test]
fn foreground() {
    let yt = "com.google.android.youtube.tv";
    let fg = parse_foreground(ACTS11, WIN11);
    assert_eq!(fg.resumed.as_deref(), Some(yt));
    assert_eq!(fg.focused_app.as_deref(), Some(yt));
    assert_eq!(fg.focused_window.as_deref(), Some(yt));
    assert_eq!(fg.package.as_deref(), Some(yt));
    let glass = parse_foreground(
        " ResumedActivity: ActivityRecord{2222 u0 com.glasslauncher/.MainActivity t5}",
        "  mCurrentFocus=null\n  mFocusedApp=ActivityRecord{2222 u0 com.glasslauncher/.MainActivity t5}",
    );
    assert_eq!(glass.package.as_deref(), Some("com.glasslauncher"));
    assert_eq!(glass.focused_window, None);
    let only_m = parse_foreground(
        "    mResumedActivity: ActivityRecord{1 u0 com.netflix.ninja/.MainActivity t9}",
        "",
    );
    assert_eq!(only_m.package.as_deref(), Some("com.netflix.ninja"));
    assert_eq!(parse_foreground("", "").package, None);
}

#[test]
fn resolve_activity() {
    let res = "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false\n\
               com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity";
    assert_eq!(resolved_component(res).as_deref(), Some(YT_ACT));
    assert_eq!(
        resolved_component("com.netflix.ninja/.MainActivity\r\n").as_deref(),
        Some("com.netflix.ninja/.MainActivity")
    );
    assert_eq!(resolved_component("No activity found"), None);
}

// ---- per-process sums (regression for Windows PowerShell 5.1 dropping a lone object's .Count) ----

#[test]
fn sums_and_single_renderer() {
    assert_eq!(sum_or_none(&[Some(63536.0)]), Some(63536.0));
    assert_eq!(sum_or_none(&[Some(63536.0), Some(1000.0)]), Some(64536.0));
    assert_eq!(sum_or_none(&[Some(63536.0), None]), None);
    assert_eq!(sum_or_none(&[]), None);
    let one = parse_renderer_pids(
        "  PID ARGS\n 4958 com.google.android.webview:sandboxed_process0:org.chromium.content.app.SandboxedProcessService0:0",
    );
    assert_eq!(one.len(), 1, "a single renderer stays a one-element list");
    let total = sum_or_none(&one.iter().map(|_| Some(63536.0)).collect::<Vec<_>>());
    assert_eq!(total, Some(63536.0));
}

// ---- processes / ticks / misc ----

#[test]
fn processes_ticks_theme_dexopt() {
    let ps = "  PID ARGS\n 4242 com.glasslauncher\n 5001 com.google.android.webview:sandboxed_process0:org.chromium.content.app.SandboxedProcessService0:0\n 777 webview_zygote";
    let r = parse_renderer_pids(ps);
    assert_eq!(r.len(), 1);
    assert_eq!(r[0].pid, "5001");
    assert_eq!(
        proc_ticks("4242 (com.glass launcher) S 1 2 3 4 5 6 7 8 9 10 1500 250 0 0 20"),
        Some(1750.0)
    );
    assert_eq!(proc_ticks("garbage"), None);
    assert_eq!(expected_theme(20), "dark");
    assert_eq!(expected_theme(7), "light");
    assert_eq!(expected_theme(6), "dark");
    let pkg = "Dexopt state:\n  [com.glasslauncher]\n    path: /data/app/x/base.apk\n      arm: [status=speed-profile] [reason=install]";
    assert_eq!(dexopt_status(pkg).as_deref(), Some("speed-profile"));
}

// ---- stats ----

#[test]
fn statistics() {
    let st = stats(&[1193.0; 10]).unwrap();
    assert!(st.all_identical);
    assert_eq!(st.iqr, 0.0);
    let st2 = stats(&[10.0, 20.0, 30.0, 40.0, 50.0]).unwrap();
    assert_eq!(st2.median, 30.0);
    assert_eq!(st2.q1, 20.0);
    assert_eq!(st2.iqr, 20.0);
    assert!(!st2.all_identical);
    assert_eq!(stats(&[1.0, 2.0, 3.0, 4.0]).unwrap().median, 2.5);
    assert!(stats(&[]).is_none());
    assert!(
        !stats(&[5.0, 5.0]).unwrap().all_identical,
        "needs at least three samples"
    );
}

// ---- harness v4 helpers ----

fn stopped() -> ActivityState {
    ActivityState {
        found: true,
        state: Some("STOPPED".into()),
        visible: Some(false),
        header: Some("h".into()),
    }
}

fn fg(pkg: Option<&str>) -> ForegroundInfo {
    ForegroundInfo {
        package: pkg.map(str::to_string),
        ..ForegroundInfo::default()
    }
}

#[test]
fn warm_relaunch_and_coverage() {
    assert!(is_warm_relaunch_warning(
        "Activity not started, its current task has been brought to the front"
    ));
    assert!(!is_warm_relaunch_warning(
        "Activity not started, intent has been delivered to currently running top-most instance."
    ));
    assert!(is_warm_relaunch_warning(""));
    let pkg = "com.glasslauncher";
    assert!(glass_covered(&fg(Some("com.netflix.ninja")), &stopped(), pkg).ok);
    assert!(
        glass_covered(&fg(Some("com.google.android.gms")), &stopped(), pkg).ok,
        "trampolined package"
    );
    assert!(!glass_covered(&fg(Some(pkg)), &stopped(), pkg).ok);
    let paused = ActivityState {
        found: true,
        state: Some("PAUSED".into()),
        ..ActivityState::default()
    };
    let c = glass_covered(&fg(Some("x.y")), &paused, pkg);
    assert!(!c.ok);
    assert!(c
        .reason
        .unwrap()
        .contains("x.y is in front but Glass is PAUSED"));
    assert!(!glass_covered(&fg(None), &stopped(), pkg).ok);
    assert!(!glass_covered(&fg(Some("x")), &ActivityState::default(), pkg).ok);
}

#[test]
fn service_attribution_and_selection() {
    let svc = "  * ServiceRecord{51d0 u0 com.glasslauncher/org.chromium.content.app.SandboxedProcessService0:0}\n    app=ProcessRecord{2b7 4958:com.google.android.webview:sandboxed_process0:org.chromium.content.app.SandboxedProcessService0:0/u0i9}\n    app=ProcessRecord{9a1 3210:com.glasslauncher/u0a98}";
    assert_eq!(
        service_process_pids(svc, "3210", ""),
        vec!["4958".to_string()]
    );
    assert!(service_process_pids("", "3210", "").is_empty());

    let r = |pid: &str, name: &str| Renderer {
        pid: pid.into(),
        name: name.into(),
    };
    let cand = vec![r("4958", "r0"), r("6123", "r1")];
    let attributed = select_glass_renderers(&cand, &["4958".to_string()]);
    assert_eq!(
        attributed
            .renderers
            .iter()
            .map(|x| x.pid.as_str())
            .collect::<Vec<_>>(),
        vec!["4958"]
    );
    assert_eq!(attributed.attribution, "dumpsys activity services");
    let amb = select_glass_renderers(&cand, &[]);
    assert!(amb.error.unwrap().starts_with("2 WebView renderer"));
    assert!(amb.renderers.is_empty());
    assert_eq!(select_glass_renderers(&cand[..1], &[]).renderers.len(), 1);
    assert_eq!(
        select_glass_renderers(&cand, &["7777".to_string()])
            .renderers
            .len(),
        0,
        "other apps' renderers only"
    );
    assert_eq!(select_glass_renderers(&[], &[]).attribution, "none running");
}

// ---- harness v5: REAL captures from the owner's VIP7802 smoke run (2026-11-12, Android 11, WebView 157) ----

#[test]
fn real_vip7802_service_attribution() {
    let svc = fx("dumpsys-activity-services.txt");
    // utilityhub's renderer (pid 1548) is excluded because `dumpsys activity services <pkg>` prefix-matches
    assert_eq!(
        service_process_pids(&svc, "13040", "com.glasslauncher"),
        vec!["13074".to_string()]
    );
    assert!(
        service_process_pids(&svc, "13040", "").contains(&"1548".to_string()),
        "unfiltered dump also picks utilityhub"
    );
    let cand = vec![Renderer {
        pid: "13074".into(),
        name: "com.google.android.webview:sandboxed_process0:org.chromium.content.app.Sand".into(),
    }];
    let sel = select_glass_renderers(
        &cand,
        &service_process_pids(&svc, "13040", "com.glasslauncher"),
    );
    assert_eq!(sel.attribution, "dumpsys activity services");
    assert_eq!(
        parse_meminfo(&fx("meminfo-renderer.txt")).pss_kb,
        Some(70310)
    );
}

#[test]
fn real_vip7802_package_identity() {
    let id = parse_package_identity(&fx("dumpsys-package.txt"));
    assert_eq!(id.version_name.as_deref(), Some("1.5"));
    assert_eq!(id.version_code, Some(6));
    assert_eq!(
        id.primary_cpu_abi, None,
        "null primaryCpuAbi = no native library"
    );
    assert_eq!(id.signatures.as_deref(), Some("f30c21bb"));
    let kind = build_kind(&id, None);
    assert!(kind.starts_with("no native library"));
    assert!(kind.contains("NOT a Rust-enabled Glass 2.0 build"));
}

#[test]
fn build_kind_and_rust_core() {
    let with_abi = PackageIdentity {
        primary_cpu_abi: Some("armeabi-v7a".into()),
        ..PackageIdentity::default()
    };
    assert!(build_kind(&with_abi, None).starts_with("has a native library (armeabi-v7a)"));
    let ok = parse_rust_core_status("11-12 I GlassRust: Rust core v0.1.0 (ok)");
    assert_eq!(
        build_kind(&with_abi, ok.as_ref()),
        "glass2 (Rust core v0.1.0 loaded)"
    );
    let bad = parse_rust_core_status("I GlassRust: Rust core unavailable (ABI mismatch: 0.1.0;1)")
        .unwrap();
    assert!(!bad.loaded);
    assert_eq!(bad.status, "ABI mismatch: 0.1.0;1");
    assert!(parse_rust_core_status("nothing").is_none());
    let last = parse_rust_core_status(
        "I GlassRust: Rust core unavailable (x)\nI GlassRust: Rust core v0.2.0 (ok)",
    )
    .unwrap();
    assert_eq!(
        last.version.as_deref(),
        Some("0.2.0"),
        "the last load line wins"
    );
}

#[test]
fn sha256_parsing() {
    let line =
        "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855  /data/app/x/base.apk";
    assert_eq!(
        sha256_from_output(line).as_deref(),
        Some("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
    );
    assert_eq!(sha256_from_output("not a hash"), None);
}

#[test]
fn real_vip7802_gfxinfo_and_cold_start() {
    let idle = parse_gfxinfo(&fx("gfxinfo-idle.txt"));
    assert_eq!(idle.frames, Some(0));
    assert_eq!(
        idle.p50_ms, None,
        "gfxinfo prints 4950ms for an empty histogram; that is not a measurement"
    );
    assert_eq!(idle.stats_window_s, Some(35.25));
    let nav = parse_gfxinfo(&fx("gfxinfo-nav.txt"));
    assert_eq!(nav.frames, Some(418));
    assert_eq!(nav.p50_ms, Some(61));

    let cold = fx("am-start-cold.txt");
    let parts: Vec<&str> = cold.split("--- run 2").collect();
    let stale = cold_rejections(&parse_am_start(parts[0]));
    assert!(
        stale.join(";").contains("LaunchState=UNKNOWN"),
        "stale first launch is rejected with a reason: {stale:?}"
    );
    assert!(
        cold_rejections(&parse_am_start(parts[1])).is_empty(),
        "valid cold launch is accepted"
    );
}

#[test]
fn latency_probe_lines() {
    let log = "11-12 I GlassLatency: probe on ui=native\n11-12 I GlassLatency: ui=native key=22 ms=41.5 frame_ms=9.0\n\
               11-12 I GlassLatency: ui=native key=20 ms=58.25 frame_ms=11.2\n\
               11-12 I GlassLatency: ui=webview key=22 ms=80.0 frame_ms=60.1";
    assert_eq!(latency_samples(log, "native"), vec![41.5, 58.25]);
    assert_eq!(latency_samples(log, "webview"), vec![80.0]);
    assert!(latency_samples("", "native").is_empty());
}
