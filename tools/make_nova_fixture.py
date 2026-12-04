#!/usr/bin/env python3
"""Builds a synthetic Nova Launcher backup (.novabackup) matching docs/nova-import.md.

Uses apps present on a stock emulator image. Usage: make_nova_fixture.py out.novabackup
"""
import os
import sqlite3
import sys
import tempfile
import zipfile


def intent(cmp):
    return ("#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;"
            f"launchFlags=0x10200000;component={cmp};end")


GMAIL = "com.google.android.gm/.ConversationListActivityGmail"
MAPS = "com.google.android.apps.maps/com.google.android.maps.MapsActivity"
PHOTOS = "com.google.android.apps.photos/.home.HomeActivity"
SETTINGS = "com.android.settings/.Settings"
CHROME = "com.android.chrome/com.google.android.apps.chrome.Main"
CLOCK = "com.google.android.deskclock/com.android.deskclock.DeskClock"
CAL = "com.google.android.calendar/com.android.calendar.AllInOneActivity"
YT = "com.google.android.youtube/.app.honeycomb.Shell$HomeActivity"
DIALER = "com.google.android.dialer/.extensions.GoogleDialtactsActivity"
MSG = "com.google.android.apps.messaging/.ui.ConversationListActivity"
CONTACTS = "com.google.android.contacts/com.android.contacts.activities.PeopleActivity"
FILES = "com.google.android.documentsui/com.android.documentsui.LauncherActivity"
MISSING = "com.example.not.installed/.Main"
NOVA_ACTION = "#Intent;action=com.teslacoilsw.launcher.ACTION;S.LAUNCHER_ACTION=APP_DRAWER;end"

# _id,title,intent,container,screen,cellX,cellY,spanX,spanY,itemType,provider,profileId,rank,novaFlags
# Real backups store positions as REAL (sub-grid half cells) and profileId -1 for the main user.
rows = [
    (0, None, None, None, None, 0, 0, 1, 1, -1, None, -1, 0, 0),  # Nova's empty sentinel row
    # desktop: sparse screen ids 3 and 7 (Nova 8 has no workspaceScreens table)
    (1, "Clock", intent(CLOCK), -100, 3, 0, 0, 1, 1, 0, None, -1, 0, 0),
    (2, "Calendar", intent(CAL), -100, 3, 1, 0, 1, 1, 0, None, -1, 0, 0),
    (3, None, None, -100, 3, 0, 1, 4, 1.5, 4, "com.google.android.deskclock/com.android.alarmclock.DigitalAppWidgetProvider", -1, 0, 0),
    (4, "Google", None, -100, 3, 0, 4, 1, 1, 2, None, -1, 0, 0),
    (5, None, intent(GMAIL), 4, 0, 0, 0, 1, 1, 0, None, -1, 1, 0),
    (6, None, intent(MAPS), 4, 0, 1, 0, 1, 1, 0, None, -1, 0, 0),
    (7, None, intent(PHOTOS), 4, 0, 2, 0, 1, 1, 0, None, -1, 2, 0),
    (8, None, intent(MISSING), 4, 0, 0, 1, 1, 1, 0, None, -1, 3, 0),
    (9, "Settings", intent(SETTINGS), -100, 3, 4.0, 2.5, 1, 1, 0, None, -1, 0, 0),  # half cell
    (10, "Tube", intent(YT), -100, 7, 0, 0, 1, 1, 0, None, -1, 0, 2),  # custom title
    (11, "Drawer", NOVA_ACTION, -100, 7, 4, 0, 1, 1, 1, None, -1, 0, 0),  # Nova action: skipped
    (12, "Tools", None, -100, 7, 2, 3, 1, 1, 2, None, -1, 0, 0),
    (13, None, intent(SETTINGS), 12, 0, 0, 0, 1, 1, 0, None, -1, 0, 0),
    (14, None, intent(FILES), 12, 0, 1, 0, 1, 1, 0, None, -1, 1, 0),
    # dock page 0 (slots by cellX), page 1 is ignored
    (20, None, intent(DIALER), -101, 0, 0, 0, 1, 1, 0, None, -1, 0, 0),
    (21, None, intent(MSG), -101, 0, 1, 0, 1, 1, 0, None, -1, 0, 0),
    (22, None, intent(CHROME), -101, 0, 3, 0, 1, 1, 0, None, -1, 0, 0),
    (23, None, intent(CONTACTS), -101, 1, 0, 0, 1, 1, 0, None, -1, 0, 0),
    # drawer group 1 members live in favorites (container -200 - 1)
    (30, None, intent(CAL), -201, 0, 0, 0, 1, 1, 0, None, -1, 0, 0),
    (31, None, intent(CONTACTS), -201, 0, 1, 0, 1, 1, 0, None, -1, 0, 0),
]

groups = [  # _id, title, category_id, groupType, tabOrder, hideApps
    (4, "Apps", None, "TAB_APPS", 0, None),  # Nova's own all-apps tab
    (1, "Organise", None, "TAB_APP_GROUP", 0, 1),
    (2, "Media", None, "TAB_APP_GROUP", 1, 0),
    (3, "Utilities", None, "FOLDER_APP_GROUP", 2, 1),
]
appgroups = [  # groupId, component (Nova appends #-1)
    (2, f"{PHOTOS}#-1"), (2, f"{YT}#-1"), (2, f"{CAL}#-1"),
    (3, f"{FILES}#-1"), (3, f"{SETTINGS}#-1"), (3, f"{CLOCK}#-1"),
    # groupId -100: every app placed in a drawer folder (derived index, ignored)
    (-100, f"{FILES}#-1"), (-100, f"{SETTINGS}#-1"), (-100, f"{CLOCK}#-1"),
]
allapps = [  # componentName, profileId, title, hidden
    (CLOCK, 0, "Clock", 0), (FILES, 0, "My files", 0), (MAPS, 0, "Maps", 1),
]


def make_db(path):
    db = sqlite3.connect(path)
    db.execute("""CREATE TABLE favorites (_id INTEGER PRIMARY KEY, title TEXT, intent TEXT, container INTEGER,
        screen INTEGER, cellX REAL, cellY REAL, spanX REAL, spanY REAL, itemType INTEGER,
        appWidgetId INTEGER NOT NULL DEFAULT -1, iconPackage TEXT, iconResource TEXT, icon BLOB,
        appWidgetProvider TEXT, modified INTEGER NOT NULL DEFAULT 0, restored INTEGER NOT NULL DEFAULT 0,
        profileId INTEGER DEFAULT 0, rank INTEGER NOT NULL DEFAULT 0, options INTEGER NOT NULL DEFAULT 0,
        appWidgetSource INTEGER NOT NULL DEFAULT -1, novaFlags INTEGER NOT NULL DEFAULT 0,
        flingUpIntent TEXT, flingDownIntent TEXT, customIconSource TEXT, zOrder INTEGER NOT NULL DEFAULT 0)""")
    db.executemany("""INSERT INTO favorites (_id,title,intent,container,screen,cellX,cellY,spanX,spanY,itemType,
        appWidgetProvider,profileId,rank,novaFlags) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", rows)
    db.execute("""CREATE TABLE drawer_groups (_id INTEGER PRIMARY KEY, title TEXT, category_id TEXT, groupType TEXT,
        tabOrder INTEGER, hideApps INTEGER, customIconSource TEXT)""")
    db.executemany("INSERT INTO drawer_groups (_id,title,category_id,groupType,tabOrder,hideApps) VALUES (?,?,?,?,?,?)", groups)
    db.execute("CREATE TABLE appgroups (_id INTEGER PRIMARY KEY, groupId INTEGER, component TEXT)")
    db.executemany("INSERT INTO appgroups (groupId,component) VALUES (?,?)", appgroups)
    db.execute("""CREATE TABLE allapps (_ID INTEGER PRIMARY KEY, componentName TEXT, profileId INTEGER, title TEXT,
        flags INTEGER DEFAULT 0, modified INTEGER DEFAULT 0, hidden INTEGER DEFAULT 0)""")
    db.executemany("INSERT INTO allapps (componentName,profileId,title,hidden) VALUES (?,?,?,?)", allapps)
    db.execute("CREATE TABLE customIcons (_id INTEGER PRIMARY KEY, icon BLOB)")
    db.commit()
    db.close()


prefs = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="desktop_grid">6x5 subgrid</string>
    <int name="dock_grid_cols" value="5" />
    <int name="dock_pages_count" value="2" />
    <string name="drawer_grid">7x5</string>
    <int name="desktop_default_page" value="1" />
</map>
"""

out = sys.argv[1]
with tempfile.TemporaryDirectory() as d:
    dbp = os.path.join(d, "nova.db")
    make_db(dbp)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.write(dbp, "nova.db")
        z.writestr("nova.xml", prefs)
        z.writestr("supportDetails.txt", "Synthetic Tessera test fixture\n")
print("wrote", out)
