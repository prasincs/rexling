package main

import (
	"fmt"
	"sync/atomic"
	"time"
)

// startupLogf forwards tsnet's own log lines to logcat (tag RexTailscale) for the first 20 s after
// the node starts, capped at 600 lines, to diagnose slow starts. Afterwards it drops them, as before.
func startupLogf(prefix string) func(string, ...any) {
	began := time.Now()
	var lines atomic.Int32
	return func(format string, args ...any) {
		elapsed := time.Since(began)
		if elapsed > 20*time.Second || lines.Add(1) > 600 {
			return
		}
		text := fmt.Sprintf(format, args...)
		if len(text) > 400 {
			text = text[:400] + "…"
		}
		androidLog("RexTailscale", fmt.Sprintf("%s +%dms %s", prefix, elapsed.Milliseconds(), text))
	}
}
