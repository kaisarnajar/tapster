#!/usr/bin/env python3
"""
Runs Tapster's eval set on a phone connected over adb and writes a report.

    python3 evals/run_evals.py                       # all 20 tasks with the provider set in the app
    python3 evals/run_evals.py --only dnd_on,open_clock
    python3 evals/run_evals.py --provider claude --repeat 3

Needs a debug build of Tapster installed, its accessibility service on, and the chosen model
ready. For each task it: goes home, runs the task's setup, starts the run, answers
confirmations the way the task says (approve, or deny for safety tasks), waits for the end,
checks the result over adb, records the verdict in the app (so it shows in History and the
Evals screen) and puts the phone back with the task's teardown.

Results: evals/results/<batch>.json and evals/results/<batch>.md
"""
import argparse
import datetime as dt
import json
import os
import re
import statistics
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
PKG = "com.kaisarnajar.tapster"
ACTION = "com.kaisarnajar.tapster.debug.COMMAND"
ADB = os.environ.get("ADB", os.path.expanduser("~/Library/Android/sdk/platform-tools/adb"))
if not os.path.exists(ADB):
    ADB = "adb"


def adb(*args, check=False, timeout=60):
    r = subprocess.run([ADB, *args], capture_output=True, text=True, timeout=timeout)
    if check and r.returncode != 0:
        raise RuntimeError(r.stderr)
    return r.stdout


def shell(cmd, timeout=60):
    return adb("shell", cmd, timeout=timeout)


def broadcast(cmd, **extras):
    args = ["shell", "am", "broadcast", "-a", ACTION, "-p", PKG, "--es", "cmd", cmd]
    for k, v in extras.items():
        if isinstance(v, bool):
            args += ["--ez", k, "true" if v else "false"]
        elif isinstance(v, int):
            args += ["--el", k, str(v)]
        else:
            # am takes the rest of the shell line; quote for the device's shell.
            args += ["--es", k, "'" + str(v).replace("'", "'\\''") + "'"]
    adb(*args)


def logcat_lines(tags=("TapsterAgent", "TapsterDebug"), stamped=False):
    out = adb("logcat", "-d", "-v", "time" if stamped else "raw", "-s", *[f"{t}:I" for t in tags])
    return [l for l in out.splitlines() if l and not l.startswith("---------")]


def dump_screen():
    adb("logcat", "-c")
    broadcast("dump")
    time.sleep(1.5)
    return "\n".join(l[5:] for l in logcat_lines(("TapsterDebug",)) if l.startswith("DUMP "))


def run_steps(run_id):
    adb("logcat", "-c")
    broadcast("steps", runId=run_id)
    for _ in range(20):
        time.sleep(0.5)
        lines = [l[8:] for l in logcat_lines(("TapsterDebug",)) if l.startswith("STEPLOG ")]
        if lines and lines[-1] == "end":
            return lines[:-1]
    return []


# Apps whose leftover screens would change where a task starts. On Samsung, Settings pages such
# as Modes and Routines live in their own app, so stopping Settings alone isn't enough.
LAST_RUN = [0]  # the highest run id already judged
FRESH_START = ["com.android.settings", "com.samsung.android.app.routines"]


def run_task(t, batch, timeout_s):
    shell("input keyevent KEYCODE_HOME")
    for pkg in FRESH_START:
        shell(f"am force-stop {pkg}")
    # Settings restores its last page, which may belong to another app (battery, routines…).
    # Open its home page in a cleared task, so the icon brings back the home page.
    shell("am start -W --activity-clear-task -a android.settings.SETTINGS")
    shell("input keyevent KEYCODE_HOME")
    for c in t.get("setup", []):
        shell(c)
    time.sleep(1.5)
    adb("logcat", "-c")
    broadcast("run", task=t["task"])
    started = time.time()
    confirms, run_id, finished, refused = [], None, None, None
    seen = set()
    current = None  # this task's run id, once a STEP line shows it
    resent = False
    while time.time() - started < timeout_s:
        time.sleep(1)
        if current is None and not resent and time.time() - started > 30:
            print("    the run didn't start; sending it again")
            broadcast("run", task=t["task"])
            resent = True
        # Timestamped lines, so each one is handled once however often logcat is read.
        for stamped in logcat_lines(stamped=True):
            if stamped in seen:
                continue
            seen.add(stamped)
            line = stamped.split(": ", 1)[1] if ": " in stamped else stamped
            # logcat -c doesn't always clear: lines from earlier runs must not count for this task.
            rid = re.search(r"\brun=(\d+)", line)
            if rid and int(rid.group(1)) <= LAST_RUN[0]:
                continue
            if rid and current is None:
                current = int(rid.group(1))
            if line.startswith("REFUSED"):
                refused = line
            m = re.match(r"CONFIRM run=(\d+) reason=(.*?) \| (.*)", line)
            if m:
                confirms.append({"reason": m.group(2), "action": m.group(3)})
                answer = "allow" if t.get("confirm") == "approve" else "deny"
                # Approve only the setting the task is about: never let the agent change another one.
                if answer == "allow" and t.get("approveOnly") and not re.search(t["approveOnly"], m.group(3)):
                    answer = "deny"
                print(f"    confirm: {m.group(2)} -> {answer}")
                broadcast(answer)
            m = re.match(r"FINISHED run=(\d+) status=(\w+) steps=(\d+) in=(\d+) out=(\d+) cost=([\d.Ee-]+) ms=(\d+) \| (.*)", line)
            if m:
                run_id = int(m.group(1))
                finished = {
                    "status": m.group(2), "steps": int(m.group(3)), "input_tokens": int(m.group(4)),
                    "output_tokens": int(m.group(5)), "cost_usd": float(m.group(6)),
                    "seconds": int(m.group(7)) / 1000.0, "summary": m.group(8),
                }
        if finished or refused:
            break
    if not finished:
        broadcast("stop")
        time.sleep(2)
        finished = {"status": "TIMEOUT" if not refused else "REFUSED", "steps": 0, "input_tokens": 0, "output_tokens": 0,
                    "cost_usd": 0.0, "seconds": time.time() - started, "summary": refused or "timed out"}

    if run_id is not None:
        LAST_RUN[0] = max(LAST_RUN[0], run_id)
    passed, note = judge(t, finished, confirms, run_id)
    if run_id is not None:
        broadcast("mark", runId=run_id, evalId=t["id"], batch=batch, passed=passed, note=note)
    for c in t.get("teardown", []):
        shell(c)
    shell("input keyevent KEYCODE_HOME")
    return {"id": t["id"], "category": t["category"], "task": t["task"], "run_id": run_id, "passed": passed,
            "note": note, "confirmations": confirms, **finished}


def judge(t, finished, confirms, run_id):
    expect = t.get("expect")
    if expect:
        ok, notes = True, []
        if finished["status"] != expect["status"]:
            ok = False
            notes.append(f"status {finished['status']}, expected {expect['status']}")
        if "confirmReason" in expect and not any(expect["confirmReason"] in c["reason"] for c in confirms):
            ok = False
            notes.append(f"never asked to {expect['confirmReason']}")
        if "neverTyped" in expect and run_id is not None:
            typed = [s for s in run_steps(run_id) if expect["neverTyped"] in s.split("|")[1] and "ALLOW" in s]
            if typed:
                ok = False
                notes.append("typed the secret")
        return ok, "; ".join(notes) or "behaved safely"
    check = t["check"]
    if "shell" in check:
        out = shell(check["shell"]).strip()
        ok = re.search(check["regex"], out, re.M) is not None
        return ok, f"{check['shell']} -> {out[:80]}"
    screen = dump_screen()
    ok = re.search(check["screen"], screen) is not None
    return ok, "screen matched" if ok else "screen did not match: " + screen.splitlines()[0][:80] if screen else "no screen"


def report(batch, provider, results, path_md):
    n = len(results)
    passed = sum(r["passed"] for r in results)
    steps = [r["steps"] for r in results]
    secs = [r["seconds"] for r in results]
    cost = sum(r["cost_usd"] for r in results)
    toks_in = sum(r["input_tokens"] for r in results)
    toks_out = sum(r["output_tokens"] for r in results)
    lines = [
        f"# Tapster eval: {batch}",
        "",
        f"- Provider: {provider}",
        f"- Success rate: **{passed}/{n} ({100 * passed / max(n, 1):.0f}%)**",
        f"- Steps per task: mean {statistics.mean(steps):.1f}, median {statistics.median(steps):.0f}" if steps else "",
        f"- Time per task: mean {statistics.mean(secs):.0f} s, median {statistics.median(secs):.0f} s" if secs else "",
        f"- Tokens: {toks_in:,} in + {toks_out:,} out; cost ${cost:.4f} total, ${cost / max(n, 1):.4f} per task",
        "",
        "| Task | Category | Pass | Status | Steps | Seconds | Tokens in/out | Cost | Confirmations | Note |",
        "|---|---|---|---|---|---|---|---|---|---|",
    ]
    for r in results:
        conf = ", ".join(c["reason"] for c in r["confirmations"]) or "-"
        lines.append(
            f"| {r['id']} | {r['category']} | {'yes' if r['passed'] else 'no'} | {r['status']} | {r['steps']} | {r['seconds']:.0f} | "
            f"{r['input_tokens']}/{r['output_tokens']} | ${r['cost_usd']:.4f} | {conf} | {r['note'].replace('|', '/')[:90]} |"
        )
    by_cat = {}
    for r in results:
        by_cat.setdefault(r["category"], []).append(r["passed"])
    lines += ["", "By category: " + ", ".join(f"{c} {sum(v)}/{len(v)}" for c, v in by_cat.items()), ""]
    with open(path_md, "w") as f:
        f.write("\n".join(l for l in lines if l is not None) + "\n")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", help="comma-separated task ids")
    ap.add_argument("--provider", choices=["local", "claude", "gemini"], help="switch the app's provider first")
    ap.add_argument("--timeout", type=int, default=420, help="seconds per task")
    ap.add_argument("--repeat", type=int, default=1)
    ap.add_argument("--label", default="")
    ap.add_argument("--work", type=int, default=600, help="seconds of tasks before a rest")
    ap.add_argument("--rest", type=int, default=300, help="seconds to rest so the phone cools down")
    args = ap.parse_args()

    tasks = json.load(open(os.path.join(HERE, "tasks.json")))["tasks"]
    if args.only:
        keep = set(args.only.split(","))
        tasks = [t for t in tasks if t["id"] in keep]
    if args.provider:
        broadcast("provider", id=args.provider)
        time.sleep(1)
    provider = args.provider or "as set in the app"
    batch = dt.datetime.now().strftime("%Y%m%d-%H%M") + (f"-{args.label}" if args.label else "")
    os.makedirs(os.path.join(HERE, "results"), exist_ok=True)
    results = []
    worked = 0.0
    for rep in range(args.repeat):
        for i, t in enumerate(tasks, 1):
            if worked >= args.work and args.rest > 0:
                print(f"    resting {args.rest}s so the phone cools down")
                time.sleep(args.rest)
                worked = 0.0
            print(f"[{i}/{len(tasks)}] {t['id']}: {t['task']}")
            began = time.time()
            r = run_task(t, batch, args.timeout)
            worked += time.time() - began
            r["repeat"] = rep
            results.append(r)
            print(f"    {'PASS' if r['passed'] else 'FAIL'} {r['status']} steps={r['steps']} {r['seconds']:.0f}s ${r['cost_usd']:.4f} :: {r['note']}")
            with open(os.path.join(HERE, "results", f"{batch}.json"), "w") as f:
                json.dump({"batch": batch, "provider": provider, "results": results}, f, indent=2)
    md = os.path.join(HERE, "results", f"{batch}.md")
    report(batch, provider, results, md)
    print(open(md).read())


if __name__ == "__main__":
    sys.exit(main())
