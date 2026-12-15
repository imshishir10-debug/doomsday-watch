#!/usr/bin/env python3
"""
Avengers: Doomsday ticket watcher for starcineplex.com
- Reloads the page every INTERVAL seconds, 24/7
- Keeps your computer awake while running
- When tickets appear (or the page changes): fullscreen red alert, siren,
  auto-opens the site, and optional phone push (ntfy / Telegram)

COMPUTER (Windows/Mac/Linux):
  pip install playwright && playwright install chromium
  python ticket_watch.py --test     (check sound + popup)
  python ticket_watch.py            (run it)

ANDROID (Termux from F-Droid + Termux:API app from F-Droid):
  pkg update && pkg install python termux-api
  python ticket_watch.py --test
  python ticket_watch.py
  (Android has no Chromium for Playwright, so it uses plain HTTP there.)
"""
import hashlib, os, platform, re, subprocess, sys, threading, time, urllib.parse, urllib.request, webbrowser
from datetime import datetime

# ───────────── SETTINGS ─────────────
URL = "https://starcineplex.com/movies/avengers-doomsday"
INTERVAL = 60                      # seconds between refreshes
HEADLESS = True                    # set False if the site blocks the hidden browser

# Words that mean "tickets are on sale". Alarm fires when a NEW one appears.
AVAILABLE_WORDS = ["book now", "buy ticket", "buy tickets", "book ticket", "book tickets",
                   "select showtime", "select seat", "choose seat", "get ticket", "get tickets", "showtimes"]
# Words that mean "not yet". Alarm fires when these DISAPPEAR.
NOT_YET_WORDS = ["coming soon", "tickets not available", "not available yet", "stay tuned"]
ALERT_ON_ANY_CHANGE = True         # also alarm if the page text changes at all

# Phone alerts (optional but recommended): install the free "ntfy" app, subscribe to a
# secret topic name of your choice, and put the same name here.
NTFY_TOPIC = ""                    # e.g. "avengers-watch-93k2x"
TELEGRAM_TOKEN = ""                # optional
TELEGRAM_CHAT_ID = ""              # optional
# ────────────────────────────────────

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/124.0 Safari/537.36")
stop_event = threading.Event()
IS_TERMUX = "com.termux" in os.environ.get("PREFIX", "") or os.path.isdir("/data/data/com.termux")


def sh(*cmd):
    try:
        return subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except Exception:
        return None


def _find_alarm():
    d = "/system/media/audio/alarms"
    try:
        fs = sorted(f for f in os.listdir(d) if f.endswith((".ogg", ".mp3")))
    except OSError:
        return None
    return os.path.join(d, fs[0]) if fs else None


ALARM_SOUND = _find_alarm() if IS_TERMUX else None
LOG = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ticket_watch.log")


def log(msg):
    line = f"[{datetime.now():%Y-%m-%d %H:%M:%S}] {msg}"
    print(line, flush=True)
    try:
        with open(LOG, "a", encoding="utf-8") as f:
            f.write(line + "\n")
    except OSError:
        pass


# ───────────── keep awake ─────────────
def keep_awake(first=False):
    s = platform.system()
    try:
        if IS_TERMUX:
            if first:
                sh("termux-wake-lock")
        elif s == "Windows":
            import ctypes  # re-asserted every loop; ES_CONTINUOUS|SYSTEM|DISPLAY
            ctypes.windll.kernel32.SetThreadExecutionState(0x80000000 | 0x1 | 0x2)
        elif first and s == "Darwin":
            subprocess.Popen(["caffeinate", "-dims", "-w", str(os.getpid())])
        elif first:
            subprocess.Popen(["systemd-inhibit", "--what=idle:sleep", "--who=ticket-watch",
                              "--why=monitoring", f"--", "tail", f"--pid={os.getpid()}", "-f", "/dev/null"],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except Exception as e:
        if first:
            log(f"Could not set keep-awake ({e}). Disable sleep in your OS power settings.")


# ───────────── fetching ─────────────
class Browser:
    def __init__(self):
        self.pw = self.b = self.page = None

    def start(self):
        from playwright.sync_api import sync_playwright
        self.pw = sync_playwright().start()
        self.b = self.pw.chromium.launch(headless=HEADLESS)
        ctx = self.b.new_context(user_agent=UA, viewport={"width": 1366, "height": 900})
        self.page = ctx.new_page()

    def get(self):
        if not self.page:
            self.start()
        self.page.goto(URL, wait_until="domcontentloaded", timeout=45000)
        self.page.wait_for_timeout(4000)  # let JS render
        text = self.page.inner_text("body")
        links = self.page.eval_on_selector_all("a", "els => els.map(e => e.href)")
        links = [l for l in links if re.search(r"ticket|book|seat|showtime|checkout|cart", l, re.I)]
        return text + "\n" + "\n".join(sorted(set(links)))

    def close(self):
        for obj, fn in ((self.b, "close"), (self.pw, "stop")):
            try:
                getattr(obj, fn)()
            except Exception:
                pass
        self.pw = self.b = self.page = None


BROWSER = Browser()
_warned_fallback = False


def http_fetch():
    req = urllib.request.Request(URL, headers={"User-Agent": UA, "Accept-Language": "en"})
    html = urllib.request.urlopen(req, timeout=30).read().decode("utf-8", "ignore")
    html = re.sub(r"<script.*?</script>|<style.*?</style>", " ", html, flags=re.S | re.I)
    return re.sub(r"<[^>]+>", " ", html)


def fetch_text():
    global _warned_fallback
    try:
        return BROWSER.get()
    except ImportError:
        if not _warned_fallback:
            log("Playwright not installed - using basic HTTP (may get blocked). "
                "Run: pip install playwright && playwright install chromium")
            _warned_fallback = True
        return http_fetch()
    except Exception:
        BROWSER.close()
        raise


# ───────────── alerts ─────────────
def siren():
    s = platform.system()
    while not stop_event.is_set():
        try:
            if IS_TERMUX:
                sh("termux-volume", "music", "15")
                sh("termux-volume", "alarm", "15")
                sh("termux-vibrate", "-d", "800", "-f")
                if ALARM_SOUND:
                    sh("termux-media-player", "play", ALARM_SOUND)
                    stop_event.wait(4)
                else:
                    sh("termux-tts-speak", "Tickets are live. Avengers Doomsday. Check now.")
            elif s == "Windows":
                import winsound
                for f in (1400, 900) * 3:
                    winsound.Beep(f, 250)
            elif s == "Darwin":
                subprocess.run(["osascript", "-e", "set volume output volume 100"])
                subprocess.run(["afplay", "/System/Library/Sounds/Sosumi.aiff"])
            else:
                subprocess.run(["paplay", "/usr/share/sounds/freedesktop/stereo/alarm-clock-elapsed.oga"],
                               stderr=subprocess.DEVNULL)
                print("\a", end="", flush=True)
        except Exception:
            print("\a", end="", flush=True)
        time.sleep(0.3)


def push(title, body, repeats=40, gap=15):
    for _ in range(repeats):
        if stop_event.is_set():
            return
        try:
            if NTFY_TOPIC:
                req = urllib.request.Request(f"https://ntfy.sh/{NTFY_TOPIC}", data=body.encode(),
                                             headers={"Title": title, "Priority": "5",
                                                      "Tags": "rotating_light", "Click": URL})
                urllib.request.urlopen(req, timeout=15)
            if TELEGRAM_TOKEN and TELEGRAM_CHAT_ID:
                q = urllib.parse.urlencode({"chat_id": TELEGRAM_CHAT_ID, "text": f"{title}\n{body}\n{URL}"})
                urllib.request.urlopen(f"https://api.telegram.org/bot{TELEGRAM_TOKEN}/sendMessage?{q}", timeout=15)
        except Exception as e:
            log(f"Push failed: {e}")
        if not (NTFY_TOPIC or TELEGRAM_TOKEN):
            return
        stop_event.wait(gap)


def popup(msg):
    if IS_TERMUX:
        sh("termux-notification", "--title", "TICKETS LIVE?", "--content", msg, "--priority", "max",
           "--sound", "--vibrate", "500,500,500,500", "--action", f"termux-open-url {URL}")
        input("\n*** ALARM RINGING - press Enter to stop ***\n")
        stop_event.set()
        return
    try:
        import tkinter as tk
    except Exception:
        input("ALARM! Press Enter to stop...")
        return
    root = tk.Tk()
    root.attributes("-topmost", True)
    try:
        root.attributes("-fullscreen", True)
    except Exception:
        root.geometry("1200x800")
    label = tk.Label(root, text=f"🚨 {msg} 🚨\n\nAVENGERS: DOOMSDAY", font=("Arial", 48, "bold"),
                     fg="white", bg="red", wraplength=1100)
    label.pack(expand=True, fill="both")
    tk.Button(root, text="OPEN TICKET PAGE", font=("Arial", 28, "bold"),
              command=lambda: webbrowser.open(URL)).pack(pady=10)

    def stop():
        stop_event.set()
        root.destroy()

    tk.Button(root, text="STOP ALARM", font=("Arial", 24), command=stop).pack(pady=30)
    state = {"on": True}

    def flash():
        c = "red" if state["on"] else "#8b0000"
        root.configure(bg=c)
        label.configure(bg=c)
        state["on"] = not state["on"]
        root.after(400, flash)

    flash()
    root.protocol("WM_DELETE_WINDOW", stop)
    root.mainloop()


def alarm(reason):
    stop_event.clear()
    log(f"ALARM: {reason}")
    if IS_TERMUX:
        sh("termux-open-url", URL)
    else:
        webbrowser.open(URL)
    threading.Thread(target=siren, daemon=True).start()
    threading.Thread(target=push, args=("TICKETS LIVE?", reason), daemon=True).start()
    popup(reason)
    stop_event.set()
    if IS_TERMUX:
        sh("termux-media-player", "stop")


# ───────────── main loop ─────────────
def main():
    if "--test" in sys.argv:
        alarm("TEST ALARM - sound and popup work")
        return
    keep_awake(first=True)
    log(f"Watching {URL} every {INTERVAL}s. Ctrl+C to quit.")
    baseline_hits = None
    prev_not_yet = None
    last_hash = None
    fails = 0
    while True:
        t0 = time.time()
        keep_awake()
        try:
            text = fetch_text()
            fails = 0
            low = text.lower()
            hits = {w for w in AVAILABLE_WORDS if w in low}
            not_yet = any(w in low for w in NOT_YET_WORDS)
            h = hashlib.md5(re.sub(r"\s+", " ", low).encode()).hexdigest()
            if baseline_hits is None:
                log(f"Baseline set. 'On sale' words already on page: {sorted(hits) or 'none'}; "
                    f"'not yet' text present: {not_yet}")
            else:
                if hits - baseline_hits:
                    alarm(f"New ticket wording: {sorted(hits - baseline_hits)}")
                elif prev_not_yet and not not_yet:
                    alarm("'Coming soon' text is gone!")
                elif ALERT_ON_ANY_CHANGE and h != last_hash:
                    alarm("Page content changed - check now!")
                else:
                    log("Checked: no change.")
            baseline_hits, prev_not_yet, last_hash = hits, not_yet, h
        except KeyboardInterrupt:
            raise
        except Exception as e:
            fails += 1
            log(f"Fetch failed ({fails}): {e}")
            if fails == 5:
                push("Watcher trouble", "5 failed checks in a row - the site may be blocking the monitor.", repeats=1)
        time.sleep(max(1, INTERVAL - (time.time() - t0)))


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        BROWSER.close()
        log("Stopped.")
