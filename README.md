# Denton Transit Companion

An Android app for getting around Denton, Texas by DCTA bus and train, built around how UNT students commute:
between the main campus and Discovery Park, and in time for a class.

It downloads the schedule that the Denton County Transportation Authority (DCTA) publishes, stores it on the phone
and works offline from then on.

**This is an unofficial app. It is not made or endorsed by DCTA or the University of North Texas. Every time it shows
is a scheduled time. It does not track buses.**

| Home | Trip by class time | Stop | Dark theme |
| --- | --- | --- | --- |
| ![Home screen with the next scheduled trips from UNT's main campus to Discovery Park](docs/images/home.png) | ![A trip from Morse Transfer to Discovery Park that arrives by 1:30 PM, with a warning about a tight change](docs/images/plan.png) | ![Scheduled departures from all bays of UNT Transfer](docs/images/stop.png) | ![Home screen in the dark theme](docs/images/home-dark.png) |

Screenshots: Android 16 emulator, 23 December 2026, with the DCTA schedule published on 17 December 2026.

## What it does

- **Campus trips.** The home screen lists the next direct trips between UNT's main campus and Discovery Park in either
  direction. Set a class time and one tap plans the trip. On days without service it names the next date that has some.
- **Arrive by a deadline.** Plan between any two stops for the latest departure that still gets you there, with
  alternatives that need fewer transfers or less walking. If that is long before the deadline, or the day's last trip has
  already left, the app says so. "Leave after" works too.
- **Departures.** Upcoming scheduled departures for a stop or a whole station, today or on any date in the schedule.
- **Search** by stop name, cross street, stop number, route code or headsign.
- **Saved stops and frequent routes** on the home screen, along with recent trips.
- **Offline.** Everything except downloading a new schedule works without a connection.

## Install

Download the APK from the [latest release](https://github.com/mislam09/denton-transit-companion/releases/latest) and
open it on a phone with Android 8.0 or later. Android asks you to allow installs from the app you opened it with. The
APK is signed with a debug key, because the project has no store release.

On first start the app downloads the schedule, which is about 300 KB.

## Build

You need JDK 21 and an Android SDK with platform 37.1. Set `ANDROID_HOME` to the SDK, then:

```sh
git clone https://github.com/mislam09/denton-transit-companion.git
cd denton-transit-companion
./gradlew :app:installDebug        # on a connected device or emulator
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
```

The debug build and the device tests use their own application id, so they leave an installed release and what is saved
in it alone.

## How it works

```
:core   Kotlin/JVM, no Android   GTFS reading, service calendars, trip planning, search
:app    Android                  download, Room storage, view models, Compose screens
```

**Import.** The app asks DCTA's server for the feed with the `ETag` of the copy it has, so an unchanged schedule is not
downloaded again. After a successful check the next automatic one is due 12 hours later, or when a stored schedule takes
over, and runs only while the app is open. A new feed is checked first. It is rejected if

- a row of its calendar cannot be read or ends before it starts,
- more than 1% of the trips it mentions are unusable, for instance because their route or a stop is missing or their
  service has no date to run on, or
- a route or service that its trips belong to has no usable trip left.

Then it replaces the old one in a single Room transaction. If the download, the check or the write fails, the old
schedule stays in use, and the app tries again when it is next opened, when a connection returns or when the date
changes. Until DCTA replaces a rejected feed, each of these attempts downloads it again. The home screen says when a
feed was rejected. This is not stored, so after a restart it appears once the app has tried again. A schedule that DCTA
publishes before it starts is kept on the phone and takes over on its first day, with or without a connection. Saved
stops, routes and recent trips are kept separately. They survive an update even if DCTA removes the stop, and follow it
by name if its id changes.

**Service days.** Times past 24:00:00 belong to the previous service day, so just after midnight the app also looks at
yesterday's trips. Times count from noon minus 12 hours in DCTA's time zone, as GTFS defines them, which keeps the
schedule right on the days when clocks change. Holidays come from `calendar_dates.txt`. Dates outside the schedule are
reported as such.

**Trip planning.** The planner is a multi-criteria [RAPTOR](https://doi.org/10.1287/trsc.2014.0534) search run backwards
from the deadline. It finds the exact Pareto set over latest departure, number of rides and walking time for up to four
rides, and of equal options the one that arrives first. It looks at the four hours before the deadline, and at the rest
of the day when they have nothing. The app then hides options that save only a few steps by leaving much earlier. "Leave
after" finds the earliest arrival by bisecting on the deadline, so there is one search to get right instead of two. It
also offers trips that arrive up to 15 minutes later if they save a transfer or at least three minutes of walking, so a
direct bus is not hidden by a trip that arrives a minute sooner.

**Names.** Route names in DCTA's feed are single end points ("Morse Transfer" for route R3), and its bus headsigns name
the line and are the same in both directions. The app works out where each trip goes from its last stop and shows the
headsign beside it.

## Limits

- No live data. The app cannot tell whether a bus is late, full or cancelled.
- The checks on a new schedule find damage, not plausible mistakes. A wrong date or time that is possible is shown as
  DCTA published it.
- Most DCTA stops are not timepoints, which means that the bus is not held to the listed time. The app marks these
  times "approx."
- The feed has no transfer times or walking paths. Walks are estimated from straight-line distance, stretched by 30% and
  walked at 1.2 m/s, up to 10 minutes each. An arrival on foot is rounded up to the minute. Each change allows 2 minutes
  plus the walk. If DCTA adds `transfers.txt`, its rules for stops and stations take priority.
- Search knows the names in DCTA's schedule, which gives directions as "EB" or "WB". "West Hickory Street" finds nothing,
  "Hickory Street" does.
- When DCTA publishes a schedule in advance, trips from its first day on can be planned only once it has taken over.
- DCTA's feed has no GoZone on-demand service, so the app does not either.
- Campus trips depend on stops named "UNT Transfer" and "Discovery Park". If DCTA renames them, that card says so and
  the rest of the app keeps working.
- Tested on emulators with Android 8.0 and 16. It has not been tested on a physical phone.

## Tests

```sh
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug   # no device needed
./gradlew :app:connectedDebugAndroidTest                     # needs a device or emulator
```

- The planner is compared with a brute-force search that shares none of its code except the walking estimate. This runs
  on random networks with overtaking trips, midnight crossings and transfer rules for stops and stations (1,000 for
  "arrive by" and 2,500 for "leave after"), and on up to 60 random searches of the real DCTA schedule, limited to two
  rides within 90 minutes. Another 200 networks check that asking for more trips never skips one.
- Schedule tests run on an unmodified copy of the feed DCTA published on 17 December 2026. The expected values were
  read from its tables. Damaged copies of it check that a feed that has lost service is rejected.
- Device tests cover the import, failed updates, the change to a new schedule, an update from version 1.0.0's database,
  queries around midnight and the main user flows, on Android 8.0 and 16 in CI.

### Performance

`./gradlew :core:benchmark` on an Apple M6 Mac, JDK 21, 23 December 2026, with the feed above (1,845 trips):

| Step | Median | 95th percentile |
| --- | --- | --- |
| Read and validate the feed | 18.8 ms | 26.2 ms |
| Build the planner's timetable | 2.2 ms | 2.7 ms |
| Plan "arrive by", 2,000 random trips | 0.88 ms | 2.69 ms |
| Plan "leave after", 2,000 random trips | 2.25 ms | 7.64 ms |

Each row is from the run with the middle median of three, on a machine that was busy with other work. A phone is slower
than this. These figures compare changes to the code, not what a rider will see.

## Data and licenses

Schedule data: Denton County Transportation Authority, from its public
[GTFS feed](https://www.dcta.net/work-with-us/gtfs-data-for-developers/), which DCTA describes as "available for
everyone to use, explore and share". The repository holds one copy for tests; the app always downloads the current feed.

The code is under the [MIT License](LICENSE). The interface icons are from Google's Material Icons, and the app uses
Kotlin, AndroidX and Jetpack Compose. All of these are under the
[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
