# What's new

A new version appears in the car by itself when it is on Wi-Fi: press `Update now` (`อัปเดตเลย`) in the `New C5 App version` (`มี C5 App รุ่นใหม่`) box

## 0.2.29977260: Google's map stays above the car's own map

30 Dec 2026 · latest version

### Fixed

- **The car's own map covered Google's map on the driver display** Google's map is now on top. You do not need to hide the car's map
- **Before service** It also shows the car's own maps again if C5 App hid them
- **No map after the car's map app was removed** C5 App brings the map back by itself

### Improved

- **Google's map fills the driver display** Without a route it fills the whole display, and the whole round window. When you hold O to change the size, the display is dark for about 1 second first

## 0.2.29977030: Choose the language, and YouTube on the music card

30 Dec 2026

### New

- **Language** At System (ระบบ) → `Language` (`ภาษา`), pick `Same as the car` (`ตามรถ`), `ไทย` or `English` without changing the car's language. The map on the driver display follows at its next start. Still to be confirmed in the car.
- **YouTube on the music card** A clip playing in YouTube shows on the map's music card with its title, channel and pause, play and next. Its sound goes on without YouTube in front. Start the clip in YouTube first. If a small video window appears, turn off picture-in-picture for YouTube. Still to be confirmed in the car.

## 0.2.29976980: Google's map fills the round window

30 Dec 2026

### Fixed

- **Google's map on the driver display fills the circle** Without a route the map reaches the lower edge of the round window. During guidance the strip at the bottom stays for the turn sign, as before. Still to be confirmed in the car.

## 0.2.29976900: Report a problem

30 Dec 2026

### New

- **Report a problem** At System (ระบบ) → `Report a problem` (`แจ้งปัญหา`), pick a topic and send it to the developer. You can read what is sent first. No location and no account is sent. This screen is in Thai, English, Vietnamese and Malay

## 0.2.29976100: C5 App speaks English

30 Dec 2026

### New

- **C5 App is in English when the car is not set to Thai** With Thai set, everything stays as it was
- **The turn card reads Google Maps in English** Distance, time left, arrival time and rerouting. Still to be confirmed in a car
- **The new-version box lists the changes in English** When the car is not set to Thai. You see it from the version after this one

## 0.2.29976000: The music card stays with the app you heard last

29 Dec 2026

### Improved

- **The music card stays with the app you heard last** With two music apps paused, the card shows the one you heard last and no longer jumps to the other app's old song
- **Play with no song is more dependable** It starts a music app that was closed. If no sound comes within 8 seconds, that app opens so you can press play there
- **The card reads Tap to play when nothing plays** No longer the app name on two lines
- **The music card uses less of the head unit** The song details are read once per update

## 0.2.29975900: Music card on the Google Maps map

29 Dec 2026

### New

- **Music card on the Google Maps map** The song that is playing shows on the centre-screen map with its cover, title and previous, play or pause, next. It works with any music app, not with video apps. You need the latest Google Maps from the C5 Store. Tested in one car with Spotify and YouTube Music
- **Play on the card starts your last music app** When nothing plays, the card shows the music app you used last; press play to start it. Some apps may open without starting to play
- **The new-version box says what is new** The `New C5 App version` (`มี C5 App รุ่นใหม่`) box lists the changes under the version. You see it from the version after this one

### Improved

- **DMS switches hidden on cars without DMS** The DMS switches show after the car has reported DMS on or off once (start the car)

## 0.2.29974440: Google's map on the driver's screen

28 Dec 2026

### New

- **Google's map on the driver's screen** The route, your car and the arrival time from Google Maps, with C5 App's turn sign on top. Turn it on at Map (แผนที่) → `Google map` (`แผนที่ Google`). It starts switched off. You need the latest Google Maps from the C5 Store, opened once on the centre screen with its setup finished; until then the map is plain grey. While it is on, C5 App's speed limit sign, junction picture, charger pins and parking pin do not show. If it cannot open, the driver's screen keeps C5 App's own map. Tested in one car only

### Improved

- **Shorter Map (แผนที่) tab** It shows only the buttons that change the map in use, and `Map buttons open` (`ปุ่มแผนที่เปิด`) only when two Google Maps apps are installed

## 0.2.29974300: All Google apps use MicroG 8

28 Dec 2026

### Improved

- **MicroG 8** The new Google Maps, YouTube, YouTube Music and speech use MicroG 8. If it is missing, the C5 Store tells you to install it first. You may have to sign in to Google once more
- **One Google Maps** The version made for cars (Maps Automotive). Install it and check that it works, then remove the old Google Maps and MicroG 7

### Fixed

- **Turn card stuck after navigation ended** Sometimes, after the car had slept, the driver's screen kept the old turn and the gauge map was gone

## 0.2.29951182: Junction picture fills the map

12 Dec 2026

### Improved

- **Junction picture has no frame** Near a junction, the whole driver's screen map becomes the junction picture, not a small box in the middle
- **See the junction before you reach it** It zooms out by speed: below 50 km/h you see about 180 m of the road into the junction; faster than that, about 360 m
- **Shows only at junctions where you must choose a lane** Plain turns use the normal map and the arrow sign as before
- **Picture does not tilt or stutter** The road you are on points straight up even after a long drive, and the car in the picture moves more smoothly

## 0.2.29951030: Same route as Google Maps

12 Dec 2026

### Improved

- **Destination and line match Google Maps** The blue line on the driver's screen uses the same destination that Maps navigates to. It shows from the first trip. You need the latest Google Maps from the C5 Store (System (ระบบ) → `แอป` (Apps) → `Update` (`อัปเดต`))
- **No guessing the destination from its name** If a destination that matches Maps cannot be found, no line is drawn, instead of leading you to the wrong place

## 0.2.29949688: The C5 Store is the only store

11 Dec 2026

### Improved

- **Apps in the car come from the C5 Store only** Google Maps, YouTube and microG are no longer taken from other stores
- **Says clearly when Maps cannot be installed over the old one** If another version of Google Maps is already there, the store asks you to remove the old one before installing

## 0.2.29949670: Hide the original map from C5 App

11 Dec 2026

### New

- **Hide and restore the car's original map** System (ระบบ) → `Hide the stock car map` (`ซ่อนแผนที่เดิมของรถ`). Turn the switch off when you want the original map back

### Improved

- **Open the store from the System tab** System (ระบบ) → `Store` (`เปิดร้าน`) takes you into the store at once

## 0.2.29949619: Open the store with one tap

11 Dec 2026

### New

- **No need to ask for a key or enter one** Tap `Store` (`เปิดร้าน`) and you can use the C5 Store right away
- **Install page shows the status step by step** You can see whether it is waiting for you to press Allow, downloading, sending the file or installing, and you can copy the log

## 0.2.29949564: New website

11 Dec 2026

### New

- **Step-by-step install guide** Equipment, engineering menu, code and installing over a USB cable are on one page
- **Features page and C5 Store page** Read them on the website. No need to open GitHub

## 0.2.29949529: First version

11 Dec 2026

### New

- **First public download** Install from the website. After that the app updates itself
