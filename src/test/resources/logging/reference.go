package main

import (
	cc "github.com/usace-cloud-compute/cc-go-sdk"
	"log/slog"
)

func main() {
	l := cc.NewCcLogger(cc.CcLoggerInput{Manifest: "m1", Payload: "p1"})
	l.Debug("starting")
	l.Info("ready", "count", 2, "ok", true)
	l.Warn("retry")
	l.Error("failed", "errorType", "IOException")
	l.Action("running", "action", "compute")
	l.SendMessage("status", "done", slog.Int("progress", 100))
}
