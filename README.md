# Doomsday Watch

Personal ticket-availability watcher for a cinema movie page. It reloads the page about once a minute, keeps the device awake, and sounds a loud alarm when ticket wording appears or the page changes.

Defaults to `https://starcineplex.com/movies/avengers-doomsday`. Change the URL in the app or in the script settings.

## Android app (`app/`)
- Foreground service + wake lock, so it keeps running with the screen off
- Hidden in-app browser (runs the page's JavaScript)
- Full-volume alarm, vibration, full-screen alert with **Open ticket page** / **Stop alarm**
- Black and neon green theme

**Install:** download `apk/AvengersWatch.apk` to your phone and open it (allow installs from unknown sources).
**First run:** allow notifications, tap *Allow unrestricted battery*, tap *Test alarm*, then *Start watching*. Keep the phone charging.

**Build it yourself:** push this repo to GitHub. The *Build APK* workflow (Actions tab) produces a downloadable `app-debug.apk`. Or open the folder in Android Studio.

## Computer script (`desktop/ticket_watch.py`)
```
pip install playwright
playwright install chromium
python desktop/ticket_watch.py --test    # check sound and popup
python desktop/ticket_watch.py           # run
```
Optional phone push: set `NTFY_TOPIC` at the top of the script and subscribe to the same topic in the ntfy app.

## Tuning
The "tickets on sale" and "coming soon" words are guesses (`AVAIL` / `NOT_YET` in `WatchService.java`, `AVAILABLE_WORDS` / `NOT_YET_WORDS` in the script). Check the baseline line after starting and adjust them to match the site's real wording. If you get false alarms, turn off "Alarm on any page change".

## Notes
- Alerts only. It does not buy tickets for you. Log in and save your payment details beforehand.
- The site may block automated checks; the app and script warn you after repeated failures.
- For personal use. Keep the refresh rate reasonable and respect the site's terms.
