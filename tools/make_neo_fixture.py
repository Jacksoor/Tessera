#!/usr/bin/env python3
"""Builds a synthetic NeoLauncher backup (.zbk) matching docs/neo-import.md.

Uses apps present on a stock emulator image. Usage: make_neo_fixture.py out.zbk
"""
import json, sqlite3, sys, tempfile, os, zipfile

def intent(cmp):
    return ("#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;"
            f"launchFlags=0x10200000;component={cmp};end")

GMAIL = "com.google.android.gm/.ConversationListActivityGmail"
MAPS = "com.google.android.apps.maps/com.google.android.maps.MapsActivity"
PHOTOS = "com.google.android.apps.photos/.home.HomeActivity"
SETTINGS = "com.android.settings/.Settings"
CHROME = "com.android.chrome/com.google.android.apps.chrome.Main"
CAMERA = "com.google.android.GoogleCamera/com.android.camera.CameraLauncher"
CLOCK = "com.google.android.deskclock/com.android.deskclock.DeskClock"
CAL = "com.google.android.calendar/com.android.calendar.AllInOneActivity"
YT = "com.google.android.youtube/.app.honeycomb.Shell$HomeActivity"
DIALER = "com.google.android.dialer/.extensions.GoogleDialtactsActivity"
MSG = "com.google.android.apps.messaging/.ui.ConversationListActivity"
CONTACTS = "com.google.android.contacts/com.android.contacts.activities.PeopleActivity"
FILES = "com.google.android.documentsui/com.android.documentsui.LauncherActivity"
MISSING = "com.example.not.installed/.Main"

rows = [  # _id,title,intent,container,screen,cellX,cellY,spanX,spanY,itemType,provider,profileId,rank
    (1, "Clock", intent(CLOCK), -100, 0, 0, 0, 1, 1, 0, None, 0, 0),
    (2, "Calendar", intent(CAL), -100, 0, 1, 0, 1, 1, 0, None, 0, 0),
    (3, None, None, -100, 0, 0, 1, 4, 2, 4, "com.google.android.deskclock/com.android.alarmclock.DigitalAppWidgetProvider", 0, 0),
    (4, "Google", None, -100, 0, 0, 4, 1, 1, 2, None, 0, 0),
    (5, None, intent(GMAIL), 4, -1, 0, 0, 1, 1, 0, None, 0, 1),
    (6, None, intent(MAPS), 4, -1, 1, 0, 1, 1, 0, None, 0, 0),
    (7, None, intent(PHOTOS), 4, -1, 2, 0, 1, 1, 0, None, 0, 2),
    (8, None, intent(YT), 4, -1, 0, 1, 1, 1, 0, None, 0, 3),
    (9, None, intent(MISSING), 4, -1, 1, 1, 1, 1, 0, None, 0, 4),
    (10, "Tools", None, -100, 1, 3, 3, 1, 1, 2, None, 0, 0),
    (11, None, intent(SETTINGS), 10, -1, 0, 0, 1, 1, 0, None, 0, 0),
    (12, None, intent(FILES), 10, -1, 1, 0, 1, 1, 0, None, 0, 1),
    (13, "YouTube", intent(YT), -100, 1, 0, 0, 1, 1, 0, None, 0, 0),
    (20, None, intent(DIALER), -101, 0, 0, 0, 1, 1, 0, None, 0, 0),
    (21, None, intent(MSG), -101, 1, 1, 0, 1, 1, 0, None, 0, 0),
    (22, "Chat", None, -101, 2, 2, 0, 1, 1, 2, None, 0, 0),
    (23, None, intent(CONTACTS), 22, -1, 0, 0, 1, 1, 0, None, 0, 0),
    (24, None, intent(MSG), 22, -1, 1, 0, 1, 1, 0, None, 0, 1),
    (25, None, intent(CHROME), -101, 3, 3, 0, 1, 1, 0, None, 0, 0),
    (30, None, intent(CAMERA), -102, 0, 0, 0, 1, 1, 0, None, 0, 0),  # prediction: ignored
]

def make_db(path):
    db = sqlite3.connect(path)
    db.execute("""CREATE TABLE favorites (_id INTEGER PRIMARY KEY, title TEXT, intent TEXT, container INTEGER,
        screen INTEGER, cellX INTEGER, cellY INTEGER, spanX INTEGER, spanY INTEGER, itemType INTEGER,
        appWidgetId INTEGER NOT NULL DEFAULT -1, icon BLOB, appWidgetProvider TEXT, modified INTEGER NOT NULL DEFAULT 0,
        restored INTEGER NOT NULL DEFAULT 0, profileId INTEGER DEFAULT 0, rank INTEGER NOT NULL DEFAULT 0,
        options INTEGER NOT NULL DEFAULT 0, appWidgetSource INTEGER NOT NULL DEFAULT -1)""")
    db.executemany("""INSERT INTO favorites (_id,title,intent,container,screen,cellX,cellY,spanX,spanY,itemType,
        appWidgetProvider,profileId,rank) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)""", rows)
    db.commit(); db.close()

# --- DataStore protobuf ---
def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7f; n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n: return bytes(out)
def ld(field, b): return varint(field << 3 | 2) + varint(len(b)) + b
def value(v):
    if isinstance(v, bool): return varint(1 << 3) + varint(int(v))
    if isinstance(v, int): return varint(3 << 3) + varint(v)
    if isinstance(v, str): return ld(5, v.encode())
    if isinstance(v, set): return ld(6, b"".join(ld(1, s.encode()) for s in sorted(v)))
    raise TypeError(v)
def datastore(m): return b"".join(ld(1, ld(1, k.encode()) + ld(2, value(v))) for k, v in m.items())

tabs = {"version": 2, "tabs": [
    {"type": "profile{\"matchesAll\":true}}", "title": "Apps"},
    {"type": "2", "title": "Google", "color": "#ff4285f4", "hideFromAllApps": False,
     "items": [f"{GMAIL}#0", f"{MAPS}#0", f"{PHOTOS}#0", f"{YT}#0", f"{CAL}#0"]},
    {"type": "2", "title": "Tools", "hideFromAllApps": True, "items": [f"{SETTINGS}#0", f"{FILES}#0", f"{CLOCK}#0"]},
]}
prefs = {
    "desktop_grid_columns": 4, "desktop_grid_rows": 6, "dock_columns": 5, "drawer_grid_columns": 4,
    "drawer_labels_hide": False, "pref_drawer_tabs": json.dumps(tabs),
    "drawer_hidden_apps": {"com.google.android.youtube/.app.honeycomb.Shell$HomeActivity#0"},
    "drawer_protected_apps": {f"{CHROME}#0"},
}
xml = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="app_name_map">{&quot;%s#0&quot;:&quot;Mail&quot;}</string>
</map>
""" % "com.google.android.gm/com.google.android.gm.ConversationListActivityGmail"

out = sys.argv[1]
with tempfile.TemporaryDirectory() as d:
    dbp = os.path.join(d, "launcher_6_4_5.db"); make_db(dbp)
    with zipfile.ZipFile(out, "w") as z:
        z.writestr("lcbkp", json.dumps([1, "Tessera test fixture", 3, "24-11-2026 20:00:00"]))
        z.write(dbp, "launcher_6_4_5.db")
        z.writestr("neo_launcher.preferences_pb", datastore(prefs))
        z.writestr("com.android.launcher3.prefs.xml", xml)
print("wrote", out)
