# Features and how to use them

The app has 6 tabs on the right of the screen: Home (หน้าหลัก) · Map (แผนที่) · Trips (ทริป) · Windows (หน้าต่าง) · Car (รถ) · System (ระบบ)

## Google's map on the driver's screen

Google Maps' own map shows on the driver's screen, with the route, the car and the arrival time, so you do not have to look at the centre screen. C5 App's turn sign sits on top

![Google's map across the driver's screen: the route, the next turn and the arrival time](media/show-cluster-google.jpg)

![Clip: YouTube plays on the centre screen while Google's map stays on the driver's screen (the video is blurred here)](media/feat-youtube-map.mp4)

### Turn it on

1. Open the C5 Store (System (ระบบ) → `Store` (`เปิดร้าน`)). Install `MicroG 8` and sign in with your Google account, then install `Google Maps`
2. Open Google Maps on the centre screen once and finish its first setup
3. C5 App → Home (หน้าหลัก) → turn on `Cluster map` (`แผนที่หน้าปัด`, shows during navigation) or `Map always on` (`แผนที่หน้าปัดตลอด`)
4. C5 App → Map (แผนที่) → turn on `Google map` (`แผนที่ Google`)

### Using it

- Press and hold the O button on the steering wheel to switch between the frame in the middle of the driver's screen and full screen
- The `Google map` (`แผนที่ Google`) switch appears only after Google Maps from the C5 Store is installed
- Switch off = back to C5 App's own map

> **Limits:** Off at first, and tested on one car only. Until Google Maps' first setup is finished, the map is a plain grey area. If Google's map cannot open, the driver's screen uses C5 App's own map instead

## Turn card

The distance, the direction and the lane to use, from Google Maps, in front of the driver

![The turn card on the driver's screen: distance, turn arrow and lane](media/show-turn-lane.jpg)

### Turn it on

1. Home (หน้าหลัก) → turn on `Turn card` (`การ์ดเลี้ยว`)
2. Navigate with Google Maps as usual

![The C5 App home page: the switches Turn card (การ์ดเลี้ยว), Cluster map (แผนที่หน้าปัด) and Map always on (แผนที่หน้าปัดตลอด) are on the left](media/feat-cluster-switches.jpg)

> **Limits:** You must grant `Notification access`. Google Maps can be in Thai or English (English is still to be confirmed in the car). Some arrows (for example some roundabouts) do not show yet

## Google Maps on the centre screen

Google Maps made for car screens, from the C5 Store. It shows the car's battery on the map and estimates the battery left when you arrive

![Google Maps on the centre screen: car icon, 3D buildings, speed and battery bottom left](media/show-centre-maps.jpg)

### Turn it on

1. C5 App → System (ระบบ) → `Store` (`เปิดร้าน`)
2. Install `MicroG 8` first, then sign in with your Google account
3. Install `Google Maps`, then open it from the car's home page

### Using it

- The battery % comes from C5 App, so C5 App must be in the car. The battery on arrival is an estimate
- The speed beside the battery shows while C5 App is recording a trip (turn on `Automatic trips` (`ทริปอัตโนมัติ`) in the Trips (ทริป) tab)
- You can choose the car icon and 3D buildings in Google Maps' settings
- New versions of Google Maps come through the C5 Store: open the store and press `Update` (`อัปเดต`)

### Music card on the map

- The song that plays shows as a card on the map, with its cover, title and previous, play or pause and next. It works with any music app and with YouTube
- Without a route the card is under the search box. During guidance it folds and sits beside the arrival card, on the driver's side
- YouTube: start the clip in YouTube, then go back to the map. The sound goes on and the card controls it. Still to be confirmed in the car. If a small video window appears, turn off picture-in-picture for YouTube
- Choose the side, or hide the card, in Google Maps' settings → `Music card` (`การ์ดเพลง`)
- C5 App needs `Notification access`

> **Limits:** Needs internet. Charging station badges on the map are in the developer version only. Video apps other than YouTube do not show on the music card

## C5 App's own map on the driver's screen

A map that follows the car, in the frame in the middle of the driver's screen. C5 App draws it itself. Use it when `Google map` (`แผนที่ Google`) is off, or when you want a map that works without internet

![The Map (แผนที่) tab. Left: Google map (แผนที่ Google) off, all the buttons of C5 App's own map show. Right: Google map (แผนที่ Google) on, those buttons are hidden](media/feat-map-settings.jpg)

### Turn it on

1. Home (หน้าหลัก) → turn on `Cluster map` (`แผนที่หน้าปัด`, shows only during navigation) or `Map always on` (`แผนที่หน้าปัดตลอด`, shows all the time, no navigation needed)
2. Allow location when the app asks
3. Press and hold the O button on the steering wheel to switch between frame / full screen

### Settings in the Map (แผนที่) tab

- `Full screen at start` (`เต็มจอเมื่อขึ้นรถ`): the map fills the driver's screen by itself every time you start the car (it also turns on Map always on (แผนที่หน้าปัดตลอด) for you)
- `Offline map` (`แผนที่ออฟไลน์`): a map of Thailand stored in the unit (about 240 MB). It works without internet. It downloads by itself when you open the app while on Wi-Fi (it does not download over a phone hotspot). Switch off = back to the online OpenStreetMap
- `Update map` (`อัปเดตแผนที่`): checks for a newer offline map at once
- `Car icon on map` (`ไอคอนรถบนแผนที่`): choose the car picture and colour
- `Map view range` (`ระยะมองแผนที่`): press to switch Near (ใกล้) / Normal (ปกติ) / Wide (กว้าง)
- `Set Home here` (`Home = ตรงนี้`): remembers the current position as home (used with the swipe gesture `Navigate home` (`นำทางกลับบ้าน`))
- The offline map, update map, car icon and view distance buttons show only while `Google map` (`แผนที่ Google`) is off

![Choosing the car icon on the map: 8 shapes and 8 colours](media/feat-car-icon.jpg)

### Hide the car's original map (optional)

Set the permission to hide the original map on the C5 App install web page while the cable is plugged in. Then turn **C5 App → System (ระบบ) → Hide the stock car map (ซ่อนแผนที่เดิมของรถ)** on or off. Google's map does not need this. Set the permission before you sign in to Google: Android refuses once the car has an account. If it cannot be set, skip this step. If the original map comes back after the car restarts, turn the switch on again

> **Limits:** C5 App's own map has no navigation route (see the way from the turn card, or turn on `Google map` (`แผนที่ Google`)). The OpenStreetMap map needs internet

## Music on the driver's screen

The song title, artist, cover and time of the song that is playing show on the driver's screen

![The map box in the middle of the driver's screen, with the next turn and the song that is playing](media/show-cluster-box.jpg)

### Turn it on

1. Car (รถ) → `Music on cluster` (`เพลงบนหน้าปัด`) (already on from installation)
2. Play music from any app (YouTube, Spotify, etc.)

> **Limits:** You must grant `Notification access`

## DMS auto-off

Turns off the driver monitoring camera (DMS) by itself every time the car is ready to drive

### Turn it on

1. Home (หน้าหลัก) → turn on `DMS auto-off` (`DMS ปิดเอง`) and leave it on
2. The switch `DMS now` (`DMS ตอนนี้`) turns DMS on / off at once and shows the status that the car sends

If you turn DMS on yourself while driving, the app will not turn it off again until the next start (not yet confirmed in the car)

> **Limits:** Tested on the C5 Ultimate only. The DMS switches show only after the car has reported DMS on or off once (start the car), and stay hidden on cars without DMS

## Favorite button → 360 camera

Press and hold the Favorite button = open / close the 360 camera

### Turn it on

1. Car (รถ) → turn on `Favorite button → 360 camera` (`ปุ่ม Favorite → กล้อง 360`)
2. Hold the Favorite button for about 1 second. A short press still does the car's original function

> **Limits:** While the switch is on, the car's page for choosing the Favorite function does not show when you hold the button. Switch off = restores the car's original setting

## Swipe gestures (including air conditioning control)

Swipe with 2, 3 or 4 fingers on the screen to give a command, such as air conditioning, fan, temperature, 360 camera, music, back to home, open Google Maps, turn off DMS

![The Swipe gestures (ท่าปัด) page with 12 boxes (2 / 3 / 4 fingers (นิ้ว) × ← → ↓ ↑). Example settings: 3 fingers ↑ (3 นิ้ว ↑) = Fan +1 (พัดลม +1), 3 fingers ↓ (3 นิ้ว ↓) = Fan −1 (พัดลม −1), 2 fingers ↓ (2 นิ้ว ↓) = 360 camera (กล้อง 360)](media/feat-gestures.jpg)

### Set a gesture

1. Car (รถ) → `Swipe gestures` (`ท่าปัด`)
2. Press the box of the gesture you want (for example 3 fingers ↑ (3 นิ้ว ↑))
3. Choose a command (for example `Climate: fan +1` (`แอร์: พัดลม +1`))
4. Press `Done` (`เสร็จ`), then you can swipe right away. The top of the screen shows the result, for example `Fan 4 / 10` (`พัดลม 4 / 10`)

### Air conditioning commands

- Driver temperature, passenger temperature and fan, one step up or down (for example `Climate: fan +1` (`แอร์: พัดลม +1`), `Climate: fan −1` (`แอร์: พัดลม −1`))
- `Climate: toggle A/C` (`แอร์: สลับ A/C`), `Climate: toggle Auto` (`แอร์: สลับ Auto`), `Climate: toggle recirculation` (`แอร์: สลับอากาศหมุนเวียน`)
- Car (รถ) → `No 2-finger hold wallpaper` (`ปิด 2 นิ้วค้าง = วอลเปเปอร์`) closes the wallpaper edit page that opens by itself when you hold 2 fingers on the home page

> **Limits:** Air conditioning commands work only when the car is READY. The car already uses 2 fingers ← (2 นิ้ว ←) to send the map to the driver's screen. Every box starts as `Not set` (`ยังไม่ตั้ง`)

## Floating windows / split screen / shortcut bubble

Opens apps as floating windows, splits the screen between 2 apps, and gives a floating bubble for opening apps quickly. All of it is in the Windows (หน้าต่าง) tab

![The shortcut bubble when tapped: ⌂ back to home, the chosen commands (360 camera (กล้อง 360), Fan +1 / −1 (พัดลม +1 / −1)) and ⇆ recently opened apps](media/feat-bubble.jpg)

### Shortcut bubble

- `Shortcut bubble` (`วงทางลัด`): turn on the switch. A floating bubble shows on the screen. You can drag it to move it. Tap it and a row of apps shows
- `Bubble apps` (`แอปในวง`): you can choose 6 items, apps or commands (the same as swipe gestures)
- `Bubble opens apps` (`วงเปิดแอปแบบ`): Full screen (เต็มจอ) or Floating window (หน้าต่างลอย)
- In the bubble: ⌂ = back to home, ◫ = split screen (tap the left app, then the right app), ⇆ = recently opened apps

### Floating windows and split screen

- `Split screen` (`แบ่งจอ`): choose 2 apps, drag the dividing line, then `Open split` (`เปิดแบ่งจอ`). During split screen, drag the bar in the middle of the screen to change the sizes. Press ✕ to hide the bar
- `Window size` (`ขนาดหน้าต่าง`): set the size and position of the floating window
- `Close apps` (`ปิดแอป`): shows the apps that are open. Tap one to close it (the car screen has no recent-apps page to swipe apps away)

> **Limits:** You must grant `Overlay permission`. Each window has its own title bar. It is not a locked split screen. Google Maps sometimes refuses to become a floating window. An app that is working in the background (for example Maps during navigation) may not close

## Open apps when the car starts

Choose the apps that should open by themselves every time you start the car, for example music or Google Maps

![Clip: start the car and Google Maps opens by itself, on the centre screen and the driver's screen](media/feat-start.mp4)

### Turn it on

1. Car (รถ) → `Open apps at start` (`เปิดแอปตอนสตาร์ท`) → tick the apps in the order they should open
2. Turn on the switch beside it

The apps open when the car is READY after it was off for more than 1 minute. The last app in the list stays on the screen

> **Limits:** Off at first

## Dock

Uses the C5 App dock in place of the car's bar, or hides the car's dock

### Turn it on

- Car (รถ) → `C5 App dock (replaces car dock)` (`แถบล่างของ C5 App (แทนแถบของรถ)`): the same buttons as the car's bar, and you can adjust the temperature / fan
- Car (รถ) → `Hide dock` (`ซ่อนแถบล่าง`): you must turn on `Shortcut bubble` (`วงทางลัด`) first. You can bring the bar back from the `Dock` (`แถบล่าง`) box in the bubble, or with the swipe gesture `Hide or show dock` (`แถบล่าง ซ่อน/แสดง`)

> **Limits:** While the bar is hidden, swiping up from the bottom edge to open the car's air conditioning panel does not work. The bar comes back by itself when the car is turned off

## Trips and charge history

Records each trip: distance, battery % before / after, kWh used and electricity cost, with totals for today and this month. It also remembers each charge

### How to use

1. The Trips (ทริป) tab → turn on `Automatic trips` (`ทริปอัตโนมัติ`) (starts when the car is READY, ends when the car is turned off), or press `Start trip` (`เริ่มทริป`) / `End trip` (`จบทริป`) yourself
2. Set `Electricity` (`ค่าไฟ`) (baht / kWh) once

### In the list

- Each trip has a time bar: driving, charging back (regen), coasting and standing still
- Press `Charging` (`ชาร์จ`) for the charge history: battery % before / after and the estimated kWh of each charge
- Delete one trip with `Delete` (`ลบ`), or a whole list with `Clear trips` (`ล้างทริป`) or `Clear charging` (`ล้างชาร์จ`)

> **Limits:** kWh is an estimate. For a trip it comes from the car's average consumption, for a charge from the battery % gained

## Car and unit info

Values that the car's own screens do not show

- Car (รถ) → `Temperature` (`อุณหภูมิ`): the temperature outside and inside the car
- Car (รถ) → `12V battery` (`แบต 12V`): the voltage of the 12-volt battery
- System (ระบบ) → `Storage` (`พื้นที่เก็บ`): free space on the centre screen unit, and the 15 apps that use the most space

> **Limits:** A value shows once the car sends it. With the car off it may be `—`

## Wi-Fi

Choose a Wi-Fi network and enter the password (the car's settings page has no place to choose Wi-Fi)

![The System (ระบบ) tab: Choose Wi-Fi (เลือก Wi-Fi) and Before service (ก่อนเข้าศูนย์) / Resume (กลับมาใช้)](media/feat-wifi-service.jpg)

### How to use

1. Home (หน้าหลัก) → `Choose Wi-Fi` (`เลือก Wi-Fi`) or System (ระบบ) → `Choose Wi-Fi` (`เลือก Wi-Fi`)
2. Tap the network name, enter the password, press `Save` (`บันทึก`). The car will connect by itself every time

### Saved networks

- Tap a saved network to `Connect` (`เชื่อมต่อ`), `Change password` (`แก้รหัส`) or `Forget network` (`ลืมเครือข่าย`)
- System (ระบบ) → `Wi-Fi auto-join: clear` deletes every network that C5 App saved

> **Limits:** Networks saved by other apps cannot be deleted or switched from C5 App. Sometimes the car turns Wi-Fi off by itself

## Before a service centre visit

Turns off everything that C5 App changed in the car, before you send the car to the service centre

### How to use

1. System (ระบบ) → press `Before service` (`ก่อนเข้าศูนย์`). The app turns off every switch, brings back the car's dock, restores the Favorite button setting and the floating windows setting, then tells you what you must still do yourself
2. After you get the car back, press `Resume` (`กลับมาใช้`). Everything goes back to how it was

> **Limits:** The app itself stays in the car. If you also want to remove the app, remove it yourself after pressing `Before service` (`ก่อนเข้าศูนย์`)

## Language

- **What it does:** Choose C5 App's language yourself, without changing the car's language
- **Where:** System (ระบบ) → `Language` (`ภาษา`). Pick `Same as the car` (`ตามรถ`), `ไทย` or `English`
- **Same as the car:** Thai when the car is set to Thai, English for any other language
- **Limits:** The map on the driver's screen changes language at its next start. Google Maps keeps its own language. Still to be confirmed in the car

## Report a problem

- **What it does:** Sends a report to the developer. This screen uses the language chosen under `Language` (`ภาษา`). With `Same as the car` (`ตามรถ`) it is also in Vietnamese and Malay
- **Where:** System (ระบบ) → `Report a problem` (`แจ้งปัญหา`). Pick a topic, add a few words if you like, press `Send` (`ส่ง`)
- **What is sent:** Car model and software version, language, screen sizes, versions of the related apps, free space, permissions, the main switches, the state of the driver's screen map, where the app last crashed, and the words you typed. Press `See what is sent` (`ดูข้อมูลที่ส่ง`) to read it first
- **Not sent:** Location, routes, trips, Wi-Fi names, accounts and logs
- **After sending:** You get an 8-character code. To follow up, open an issue on GitHub and give the code. Reports are kept for up to 90 days
- **Limits:** Needs an internet connection

## Features that use an API (developer version)

This group of features must call outside services that cost money, so they exist only in the version that the developer uses. The version downloaded from this website does not have them yet, and you cannot enter your own API key yet

- **TomTom:**
  - On C5 App's own map: the blue route line, traffic jam colours and the speed limit sign (the general version shows the route with `Google map` (`แผนที่ Google`))
  - EV charging stations on the screen and the driver's screen, with free connectors
  - Destination search (backup)
- **Google Maps API:**
  - Finds the destination so that it matches Google Maps
  - Sends a destination from the phone to the car
  - Junction picture before a turn
- **Gemini:**
  - Voice assistant that controls the air conditioning, navigates and plays music
  - Steering wheel voice button
  - Warning when the battery is not enough
- **Telegram:** Sends a trip summary to a chat

> All other features on this page work in the general version without an API key
