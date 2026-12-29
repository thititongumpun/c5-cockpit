# Features and how to use them

The app has 6 tabs on the right of the screen: หน้าหลัก (Home) · แผนที่ (Map) · ทริป (Trips) · หน้าต่าง (Windows) · รถ (Car) · ระบบ (System)

## Google's map on the driver's screen

Google Maps' own map shows on the driver's screen, with the route, the car and the arrival time, so you do not have to look at the centre screen. C5 App's turn sign sits on top

![Google's map across the driver's screen: the route, the next turn and the arrival time](media/show-cluster-google.jpg)

![Clip: YouTube plays on the centre screen while Google's map stays on the driver's screen (the video is blurred here)](media/feat-youtube-map.mp4)

### Turn it on

1. Open the C5 Store (ระบบ (System) → `เปิดร้าน` (Open the store)). Install `MicroG 8` and sign in with your Google account, then install `Google Maps`
2. Open Google Maps on the centre screen once and finish its first setup
3. C5 App → หน้าหลัก (Home) → turn on `แผนที่หน้าปัด` (Driver's screen map, shows during navigation) or `แผนที่หน้าปัดตลอด` (Driver's screen map always)
4. C5 App → แผนที่ (Map) → turn on `แผนที่ Google` (Google map)

### Using it

- Press and hold the O button on the steering wheel to switch between the frame in the middle of the driver's screen and full screen
- The `แผนที่ Google` switch appears only after Google Maps from the C5 Store is installed
- Switch off = back to C5 App's own map

> **Limits:** Off at first, and tested on one car only. Until Google Maps' first setup is finished, the map is a plain grey area. If Google's map cannot open, the driver's screen uses C5 App's own map instead

## Turn card

The distance, the direction and the lane to use, from Google Maps, in front of the driver

![The turn card on the driver's screen: distance, turn arrow and lane](media/show-turn-lane.jpg)

### Turn it on

1. หน้าหลัก (Home) → turn on `การ์ดเลี้ยว` (Turn card)
2. Navigate with Google Maps as usual

![The C5 App home page: the switches การ์ดเลี้ยว, แผนที่หน้าปัด (Driver's screen map) and แผนที่หน้าปัดตลอด (Driver's screen map always) are on the left](media/feat-cluster-switches.jpg)

> **Limits:** You must grant `Notification access` and set the Maps language to Thai. Otherwise no distance is shown. Some arrows (for example some roundabouts) do not show yet

## Google Maps on the centre screen

Google Maps made for car screens, from the C5 Store. It shows the car's battery on the map and estimates the battery left when you arrive

![Google Maps on the centre screen: car icon, 3D buildings, speed and battery bottom left](media/show-centre-maps.jpg)

### Turn it on

1. C5 App → ระบบ (System) → `เปิดร้าน` (Open the store)
2. Install `MicroG 8` first, then sign in with your Google account
3. Install `Google Maps`, then open it from the car's home page

### Using it

- The battery % comes from C5 App, so C5 App must be in the car. The battery on arrival is an estimate
- The speed beside the battery shows while C5 App is recording a trip (turn on `ทริปอัตโนมัติ` (Automatic trips) in the ทริป (Trips) tab)
- You can choose the car icon and 3D buildings in Google Maps' settings
- New versions of Google Maps come through the C5 Store: open the store and press `อัปเดต` (Update)

> **Limits:** Needs internet. Charging station badges on the map are in the developer version only

## C5 App's own map on the driver's screen

A map that follows the car, in the frame in the middle of the driver's screen. C5 App draws it itself. Use it when `แผนที่ Google` is off, or when you want a map that works without internet

![The แผนที่ tab. Left: แผนที่ Google off, all the buttons of C5 App's own map show. Right: แผนที่ Google on, those buttons are hidden](media/feat-map-settings.jpg)

### Turn it on

1. หน้าหลัก (Home) → turn on `แผนที่หน้าปัด` (shows only during navigation) or `แผนที่หน้าปัดตลอด` (shows all the time, no navigation needed)
2. Allow location when the app asks
3. Press and hold the O button on the steering wheel to switch between frame / full screen

### Settings in the แผนที่ (Map) tab

- `เต็มจอเมื่อขึ้นรถ` (Full screen when you get in the car): the map fills the driver's screen by itself every time you start the car (it also turns on แผนที่หน้าปัดตลอด for you)
- `แผนที่ออฟไลน์` (Offline map): a map of Thailand stored in the unit (about 240 MB). It works without internet. It downloads by itself when you open the app while on Wi-Fi (it does not download over a phone hotspot). Switch off = back to the online OpenStreetMap
- `อัปเดตแผนที่` (Update map): checks for a newer offline map at once
- `ไอคอนรถบนแผนที่` (Car icon on the map): choose the car picture and colour
- `ระยะมองแผนที่` (Map view distance): press to switch ใกล้ (Near) / ปกติ (Normal) / กว้าง (Wide)
- `Home = ตรงนี้` (Home = here): remembers the current position as home (used with the swipe gesture `นำทางกลับบ้าน` (Navigate home))
- The offline map, update map, car icon and view distance buttons show only while `แผนที่ Google` is off

![Choosing the car icon on the map: 8 shapes and 8 colours](media/feat-car-icon.jpg)

### Hide the car's original map (optional)

Set the permission to hide the original map on the C5 App install web page while the cable is plugged in. Then turn **C5 App → ระบบ (System) → ซ่อนแผนที่เดิมของรถ (Hide the car's original map)** on or off. If the permission cannot be set, skip this step

> **Limits:** C5 App's own map has no navigation route (see the way from the turn card, or turn on `แผนที่ Google`). The OpenStreetMap map needs internet

## Music on the driver's screen

The song title, artist, cover and time of the song that is playing show on the driver's screen

![The map box in the middle of the driver's screen, with the next turn and the song that is playing](media/show-cluster-box.jpg)

### Turn it on

1. รถ (Car) → `เพลงบนหน้าปัด` (Music on the driver's screen) (already on from installation)
2. Play music from any app (YouTube, Spotify, etc.)

> **Limits:** You must grant `Notification access`

## DMS auto-off

Turns off the driver monitoring camera (DMS) by itself every time the car is ready to drive

### Turn it on

1. หน้าหลัก (Home) → turn on `DMS ปิดเอง` (DMS auto-off) and leave it on
2. The switch `DMS ตอนนี้` (DMS now) turns DMS on / off at once and shows the status that the car sends

If you turn DMS on yourself while driving, the app will not turn it off again until the next start (not yet confirmed in the car)

> **Limits:** Tested on the C5 Ultimate only. The DMS switches show only after the car has reported DMS on or off once (start the car), and stay hidden on cars without DMS

## Favorite button → 360 camera

Press and hold the Favorite button = open / close the 360 camera

### Turn it on

1. รถ (Car) → turn on `ปุ่ม Favorite → กล้อง 360` (Favorite button → 360 camera)
2. Hold the Favorite button for about 1 second. A short press still does the car's original function

> **Limits:** While the switch is on, the car's page for choosing the Favorite function does not show when you hold the button. Switch off = restores the car's original setting

## Swipe gestures (including air conditioning control)

Swipe with 2, 3 or 4 fingers on the screen to give a command, such as air conditioning, fan, temperature, 360 camera, music, back to home, open Google Maps, turn off DMS

![The ท่าปัด page with 12 boxes (2 / 3 / 4 นิ้ว × ← → ↓ ↑). Example settings: 3 นิ้ว ↑ = พัดลม +1, 3 นิ้ว ↓ = พัดลม −1, 2 นิ้ว ↓ = กล้อง 360 (360 camera)](media/feat-gestures.jpg)

### Set a gesture

1. รถ (Car) → `ท่าปัด` (Swipe gestures)
2. Press the box of the gesture you want (for example 3 นิ้ว ↑ (3 fingers ↑))
3. Choose a command (for example `แอร์: พัดลม +1` (A/C: fan +1))
4. Press `เสร็จ` (Done), then you can swipe right away. The top of the screen shows the result, for example `พัดลม 4 / 10` (Fan 4 / 10)

### Air conditioning commands

- Driver temperature, passenger temperature and fan, one step up or down (for example `แอร์: พัดลม +1` (A/C: fan +1), `แอร์: พัดลม −1` (A/C: fan −1))
- `แอร์: สลับ A/C` (A/C: switch A/C on or off), `แอร์: สลับ Auto` (A/C: switch Auto on or off), `แอร์: สลับอากาศหมุนเวียน` (A/C: switch air recirculation)
- รถ → `ปิด 2 นิ้วค้าง = วอลเปเปอร์` (Turn off 2-finger hold = wallpaper) closes the wallpaper edit page that opens by itself when you hold 2 fingers on the home page

> **Limits:** Air conditioning commands work only when the car is READY. The car already uses 2 นิ้ว ← (2 fingers ←) to send the map to the driver's screen. Every box starts as `ยังไม่ตั้ง` (Not set)

## Floating windows / split screen / shortcut circle

Opens apps as floating windows, splits the screen between 2 apps, and gives a floating circle for opening apps quickly. All of it is in the หน้าต่าง (Windows) tab

![The shortcut circle when tapped: ⌂ back to home, the chosen commands (กล้อง 360 (360 camera), พัดลม +1 / −1 (fan +1 / −1)) and ⇆ recently opened apps](media/feat-bubble.jpg)

### Shortcut circle

- `วงทางลัด` (Shortcut circle): turn on the switch. A floating circle shows on the screen. You can drag it to move it. Tap it and a row of apps shows
- `แอปในวง` (Apps in the circle): you can choose 6 items, apps or commands (the same as swipe gestures)
- `วงเปิดแอปแบบ` (Circle opens apps as): เต็มจอ (Full screen) or หน้าต่างลอย (Floating window)
- In the circle: ⌂ = back to home, ◫ = split screen (tap the left app, then the right app), ⇆ = recently opened apps

### Floating windows and split screen

- `แบ่งจอ` (Split screen): choose 2 apps, drag the dividing line, then `เปิดแบ่งจอ` (Open split screen). During split screen, drag the bar in the middle of the screen to change the sizes. Press ✕ to hide the bar
- `ขนาดหน้าต่าง` (Window size): set the size and position of the floating window
- `ปิดแอป` (Close apps): shows the apps that are open. Tap one to close it (the car screen has no recent-apps page to swipe apps away)

> **Limits:** You must grant `Overlay permission`. Each window has its own title bar. It is not a locked split screen. Google Maps sometimes refuses to become a floating window. An app that is working in the background (for example Maps during navigation) may not close

## Open apps when the car starts

Choose the apps that should open by themselves every time you start the car, for example music or Google Maps

![Clip: start the car and Google Maps opens by itself, on the centre screen and the driver's screen](media/feat-start.mp4)

### Turn it on

1. รถ (Car) → `เปิดแอปตอนสตาร์ท` (Open apps at start) → tick the apps in the order they should open
2. Turn on the switch beside it

The apps open when the car is READY after it was off for more than 1 minute. The last app in the list stays on the screen

> **Limits:** Off at first

## Bottom bar

Uses the C5 App bottom bar in place of the car's bar, or hides the car's bottom bar

### Turn it on

- รถ (Car) → `แถบล่างของ C5 App (แทนแถบของรถ)` (C5 App bottom bar (in place of the car's bar)): the same buttons as the car's bar, and you can adjust the temperature / fan
- รถ → `ซ่อนแถบล่าง` (Hide bottom bar): you must turn on `วงทางลัด` (Shortcut circle) first. You can bring the bar back from the `แถบล่าง` (Bottom bar) box in the circle, or with the swipe gesture `แถบล่าง ซ่อน/แสดง` (Bottom bar hide/show)

> **Limits:** While the bar is hidden, swiping up from the bottom edge to open the car's air conditioning panel does not work. The bar comes back by itself when the car is turned off

## Trips and charge history

Records each trip: distance, battery % before / after, kWh used and electricity cost, with totals for today and this month. It also remembers each charge

### How to use

1. The ทริป (Trips) tab → turn on `ทริปอัตโนมัติ` (Automatic trips) (starts when the car is READY, ends when the car is turned off), or press `เริ่มทริป` (Start trip) / `จบทริป` (End trip) yourself
2. Set `ค่าไฟ` (Electricity price) (baht / kWh) once

### In the list

- Each trip has a time bar: driving, charging back (regen), coasting and standing still
- Press `ชาร์จ` (Charges) for the charge history: battery % before / after and the estimated kWh of each charge
- Delete one trip with `ลบ` (Delete), or a whole list with `ล้างทริป` (Clear trips) or `ล้างชาร์จ` (Clear charges)

> **Limits:** kWh is an estimate. For a trip it comes from the car's average consumption, for a charge from the battery % gained

## Car and unit info

Values that the car's own screens do not show

- รถ (Car) → `อุณหภูมิ` (Temperature): the temperature outside and inside the car
- รถ → `แบต 12V` (12 V battery): the voltage of the 12-volt battery
- ระบบ (System) → `พื้นที่เก็บ` (Storage): free space on the centre screen unit, and the 15 apps that use the most space

> **Limits:** A value shows once the car sends it. With the car off it may be `—`

## Wi-Fi

Choose a Wi-Fi network and enter the password (the car's settings page has no place to choose Wi-Fi)

![The ระบบ tab: เลือก Wi-Fi (Choose Wi-Fi) and ก่อนเข้าศูนย์ / กลับมาใช้](media/feat-wifi-service.jpg)

### How to use

1. หน้าหลัก (Home) → `เลือก Wi-Fi` (Choose Wi-Fi) or ระบบ (System) → `เลือก Wi-Fi`
2. Tap the network name, enter the password, press `บันทึก` (Save). The car will connect by itself every time

### Saved networks

- Tap a saved network to `เชื่อมต่อ` (Connect), `แก้รหัส` (Change password) or `ลืมเครือข่าย` (Forget network)
- ระบบ → `Wi-Fi auto-join: clear` deletes every network that C5 App saved

> **Limits:** Networks saved by other apps cannot be deleted or switched from C5 App. Sometimes the car turns Wi-Fi off by itself

## Before a service centre visit

Turns off everything that C5 App changed in the car, before you send the car to the service centre

### How to use

1. ระบบ (System) → press `ก่อนเข้าศูนย์` (Before service centre). The app turns off every switch, brings back the car's bottom bar, restores the Favorite button setting and the floating windows setting, then tells you what you must still do yourself
2. After you get the car back, press `กลับมาใช้` (Use again). Everything goes back to how it was

> **Limits:** The app itself stays in the car. If you also want to remove the app, remove it yourself after pressing `ก่อนเข้าศูนย์`

## Features that use an API (developer version)

This group of features must call outside services that cost money, so they exist only in the version that the developer uses. The version downloaded from this website does not have them yet, and you cannot enter your own API key yet

- **TomTom:**
  - On C5 App's own map: the blue route line, traffic jam colours and the speed limit sign (the general version shows the route with `แผนที่ Google`)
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
