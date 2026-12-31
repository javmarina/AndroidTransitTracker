# AndroidTransitTracker

A transit time tracker meant to run like a kiosk. You pick the stations, lines and directions you care about, and the app shows when the next train or bus is arriving, with live data when the operator provides it and the timetable otherwise.

The idea is to give a second life to an old phone. Plug it in, stick it on the wall next to the door, and you know at a glance whether you can finish your coffee or you have to run. It does not need a recent Android version (minSdk is 23), and the screen only shows what matters: the line, the destination and the minutes left.

This repository has three things in it, not only the app. The Android app itself is in `app/`. A list of GTFS operators for the main Spanish cities is in `app/src/main/assets/transit_systems.json`. And `gtfs/` is a Kotlin library that reads GTFS feeds.

The operator list is just a JSON file with the name, city, static GTFS URL and, when it exists, the GTFS-Realtime URL of each system. It covers Barcelona, Madrid, Valencia, Seville, Malaga, Zaragoza, Bilbao and the Basque Country, among others. It is independent from the code, so adding a new operator is a matter of adding an entry to the file. Feed URLs change from time to time, so some of them may be broken when you read this.

The library exists because the one I was using before (a fork of conveyal's gtfs-lib) was not designed for phones and used a lot of memory, which is a problem when the phone is an old one. The new one streams the zip into a compact SQLite database, skips the files the app does not need, and then answers queries through indexes. Opening an already imported feed is almost instant. It also merges GTFS-Realtime updates on top of the static schedule.

To build it, open the project in Android Studio or run `./gradlew assembleDebug`. Most operators work without any configuration. TMB (Barcelona metro and bus) needs developer credentials from https://developer.tmb.cat, which you can put in your `local.properties` file as `tmb.appId` and `tmb.appKey`. Without them, TMB is simply unavailable in the app.

