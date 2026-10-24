24 real, openly-licensed nature photos used as the home screen's rotating background —
researched and curated from Wikimedia Commons (Quality and Featured pictures) and a
few hand-picked Unsplash photos, sorted into morning/day/evening/night sets.

These are NOT bundled into the APK (that would bloat a sideloaded install). They're
pushed once to the device's own external storage instead:

    adb push nature-photos /sdcard/Android/data/tv.dumbtv.home/files/nature

manifest.txt tells Nature.java which time-of-day set each photo belongs to, and
where its water is (for the glint sparkle effect) — see the comment at the top of
Nature.java for the exact format.

credits.txt lists the photographer, licence and source link for every photo. Most
are CC BY-SA, which requires this; it's also shown on-device under
Options -> Photo credits.
