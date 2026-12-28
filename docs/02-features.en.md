# Features and how to use them

The app has 6 tabs on the right of the screen: หน้าหลัก (Home) · แผนที่ (Map) · ทริป (Trips) · หน้าต่าง (Windows) · รถ (Car) · ระบบ (System)

## Turn card

- **What it does:** Left and right turns and the distance from Google Maps show on the driver's screen
- **Where to turn it on:** หน้าหลัก (Home) → `การ์ดเลี้ยว` (Turn card)
- **How to use:** Turn on the switch, then navigate with Google Maps as usual
- **Limits:** You must grant `Notification access` and set the Maps language to Thai. Otherwise no distance is shown. Some arrows (for example some roundabouts) do not show yet

![The C5 App home page: the switches การ์ดเลี้ยว, แผนที่หน้าปัด (Driver's screen map) and แผนที่หน้าปัดตลอด (Driver's screen map always) are on the left](media/feat-cluster-switches.jpg)

## Driver's screen map

**Hide or restore the car's original map (optional)** Set the permission to hide the original map on the C5 App install web page while the cable is plugged in. Then turn **C5 App → ระบบ (System) → ซ่อนแผนที่เดิมของรถ (Hide the car's original map)** on or off. If the permission cannot be set, skip this step

- **What it does:** A map that follows the car, in the frame in the middle of the driver's screen
- **Where to turn it on:** หน้าหลัก (Home) → `แผนที่หน้าปัด` (Driver's screen map) (shows only during navigation) and `แผนที่หน้าปัดตลอด` (Driver's screen map always) (shows all the time, no navigation needed)
- **How to use:** Turn on the switch, then allow location when the app asks. Press and hold the O button on the steering wheel to switch between frame / full screen
- **More settings (แผนที่ (Map) tab):**
  - `เต็มจอเมื่อขึ้นรถ` (Full screen when you get in the car): the map fills the driver's screen by itself every time you start the car (it also turns on แผนที่หน้าปัดตลอด for you)
  - `แผนที่ Google` (Google map): shows Google Maps' own map on the driver's screen instead of C5 App's, with the route and the arrival time (off at first). The switch appears once Google Maps from the C5 Store is installed. While it is on, the offline map, map update, car icon and view distance buttons are hidden, and the driver's screen has no speed limit sign, junction picture, charger pins or parking pin from C5 App. Open Google Maps on the centre screen and finish its first setup first: until then the map is a plain grey area
  - `แผนที่ออฟไลน์` (Offline map): a map of Thailand stored in the unit (about 240 MB). It works without internet. It downloads by itself when you open the app while on Wi-Fi (it does not download over a phone hotspot). Switch off = back to the online OpenStreetMap
  - `อัปเดตแผนที่` (Update map): checks for a newer offline map at once
  - `ไอคอนรถบนแผนที่` (Car icon on the map): choose the car picture and colour
  - `ระยะมองแผนที่` (Map view distance): press to switch ใกล้ (Near) / ปกติ (Normal) / กว้าง (Wide)
  - `Home = ตรงนี้` (Home = here): remembers the current position as home (used with the swipe gesture `นำทางกลับบ้าน` (Navigate home))
- **Limits:** C5 App's own map has no navigation route (see the way from the turn card, or turn on `แผนที่ Google`). The OpenStreetMap map needs internet

![The แผนที่ tab: เต็มจอเมื่อขึ้นรถ, แผนที่ออฟไลน์, อัปเดตแผนที่, Home = ตรงนี้, ไอคอนรถบนแผนที่ and ระยะมองแผนที่](media/feat-map-settings.jpg)

![Choosing the car icon on the map: 8 shapes and 8 colours](media/feat-car-icon.jpg)

## Music on the driver's screen

- **What it does:** The song title, artist, cover and time of the song that is playing show on the driver's screen
- **Where to turn it on:** รถ (Car) → `เพลงบนหน้าปัด` (Music on the driver's screen) (already on from installation)
- **How to use:** Play music from any app (YouTube, Spotify, etc.)
- **Limits:** You must grant `Notification access`

## DMS auto-off

- **What it does:** Turns off the driver monitoring camera (DMS) by itself every time the car is ready to drive
- **Where to turn it on:** หน้าหลัก (Home) → `DMS ปิดเอง` (DMS auto-off). The switch `DMS ตอนนี้` (DMS now) turns DMS on / off at once and shows the status that the car sends
- **How to use:** Leave the switch on. If you turn DMS on yourself while driving, the app will not turn it off again until the next start (not yet confirmed in the car)
- **Limits:** Tested on the C5 Ultimate only

## Favorite button → 360 camera

- **What it does:** Press and hold the Favorite button = open / close the 360 camera
- **Where to turn it on:** รถ (Car) → `ปุ่ม Favorite → กล้อง 360` (Favorite button → 360 camera)
- **How to use:** Turn on the switch, then hold the Favorite button for about 1 second. A short press still does the car's original function
- **Limits:** While the switch is on, the car's page for choosing the Favorite function does not show when you hold the button. Switch off = restores the car's original setting

## Swipe gestures (including air conditioning control)

- **What it does:** Swipe with 2, 3 or 4 fingers on the screen to give a command, such as air conditioning, fan, temperature, 360 camera, music, back to home, open Google Maps, turn off DMS
- **Where to turn it on:** รถ (Car) → `ท่าปัด` (Swipe gestures)
- **How to use:**
  1. Press the box of the gesture you want (for example 3 นิ้ว ↑ (3 fingers ↑))
  2. Choose a command (for example `แอร์: พัดลม +1` (A/C: fan +1))
  3. Press `เสร็จ` (Done), then you can swipe right away. The top of the screen shows the result, for example `พัดลม 4 / 10` (Fan 4 / 10)
- **Air conditioning:** `แอร์: อุณหภูมิคนขับ ±1°C` (A/C: driver temperature ±1°C), `แอร์: อุณหภูมิผู้โดยสาร ±1°C` (A/C: passenger temperature ±1°C), `แอร์: พัดลม ±1` (A/C: fan ±1), `แอร์: สลับ A/C` (A/C: switch A/C on or off), `แอร์: สลับ Auto` (A/C: switch Auto on or off), `แอร์: สลับอากาศหมุนเวียน` (A/C: switch air recirculation)
- **Limits:** Air conditioning commands work only when the car is READY. The car already uses 2 นิ้ว ← (2 fingers ←) to send the map to the driver's screen. Every box starts as `ยังไม่ตั้ง` (Not set)
- **More:** รถ → `ปิด 2 นิ้วค้าง = วอลเปเปอร์` (Turn off 2-finger hold = wallpaper) closes the wallpaper edit page that opens by itself when you hold 2 fingers on the home page

![The ท่าปัด page with 12 boxes (2 / 3 / 4 นิ้ว × ← → ↓ ↑). Example settings: 3 นิ้ว ↑ = พัดลม +1, 3 นิ้ว ↓ = พัดลม −1, 2 นิ้ว ↓ = กล้อง 360 (360 camera)](media/feat-gestures.jpg)

## Trips

- **What it does:** Records each trip: distance, battery % before / after, kWh used and electricity cost, with totals for today and this month
- **Where to turn it on:** The ทริป (Trips) tab
- **How to use:** Turn on the `อัตโนมัติ` (Automatic) switch (starts when the car is READY, ends when the car is turned off), or press `เริ่มทริป` (Start trip) / `จบทริป` (End trip) yourself. Set `ค่าไฟ` (Electricity price) (baht / kWh) once. Delete one trip with `ลบ` (Delete) or all trips with `ล้างทั้งหมด` (Clear all)
- **Limits:** kWh is an estimate from the car's average consumption

## Floating windows / split screen / shortcut circle

- **What it does:** Opens apps as floating windows, splits the screen between 2 apps, and gives a floating circle for opening apps quickly
- **Where to turn it on:** The หน้าต่าง (Windows) tab
- **How to use:**
  - `วงทางลัด` (Shortcut circle): turn on the switch. A floating circle shows on the screen. You can drag it to move it. Tap it and a row of apps shows
  - `แอปในวง` (Apps in the circle): you can choose 6 items, apps or commands (the same as swipe gestures)
  - `วงเปิดแอปแบบ` (Circle opens apps as): เต็มจอ (Full screen) or หน้าต่างลอย (Floating window)
  - In the circle: ⌂ = back to home, ◫ = split screen (tap the left app, then the right app), ⇆ = recently opened apps
  - `แบ่งจอ` (Split screen): choose 2 apps, drag the dividing line, then `เปิดแบ่งจอ` (Open split screen). During split screen, drag the bar in the middle of the screen to change the sizes. Press ✕ to hide the bar
  - `ขนาดหน้าต่าง` (Window size): set the size and position of the floating window
- **Limits:** You must grant `Overlay permission`. Each window has its own title bar. It is not a locked split screen. Google Maps sometimes refuses to become a floating window

![The shortcut circle when tapped: ⌂ back to home, the chosen commands (กล้อง 360 (360 camera), พัดลม +1 / −1 (fan +1 / −1)) and ⇆ recently opened apps](media/feat-bubble.jpg)

## Bottom bar

- **What it does:** Uses the C5 App bottom bar in place of the car's bar, or hides the car's bottom bar
- **Where to turn it on:** รถ (Car) → `แถบล่างของ C5 App (แทนแถบของรถ)` (C5 App bottom bar (in place of the car's bar)) and รถ → `ซ่อนแถบล่าง` (Hide bottom bar)
- **How to use:**
  - `แถบล่างของ C5 App (แทนแถบของรถ)`: the same buttons as the car's bar, and you can adjust the temperature / fan
  - `ซ่อนแถบล่าง`: you must turn on `วงทางลัด` (Shortcut circle) first. You can bring the bar back from the `แถบล่าง` (Bottom bar) box in the circle, or with the swipe gesture `แถบล่าง ซ่อน/แสดง` (Bottom bar hide/show)
- **Limits:** While the bar is hidden, swiping up from the bottom edge to open the car's air conditioning panel does not work. The bar comes back by itself when the car is turned off

## Wi-Fi

- **What it does:** Choose a Wi-Fi network and enter the password (the car's settings page has no place to choose Wi-Fi)
- **Where to turn it on:** หน้าหลัก (Home) → `เลือก Wi-Fi` (Choose Wi-Fi) or ระบบ (System) → `เลือก Wi-Fi`
- **How to use:** Tap the network name, enter the password, press `บันทึก` (Save). The car will connect by itself every time. Tap a saved network to `เชื่อมต่อ` (Connect), `แก้รหัส` (Change password) or `ลืมเครือข่าย` (Forget network). ระบบ → `Wi-Fi auto-join: clear` deletes every network that C5 App saved
- **Limits:** Networks saved by other apps cannot be deleted or switched from C5 App. Sometimes the car turns Wi-Fi off by itself

## Before a service centre visit

- **What it does:** Turns off everything that C5 App changed in the car, before you send the car to the service centre
- **Where to turn it on:** ระบบ (System) → `ก่อนเข้าศูนย์` (Before service centre)
- **How to use:** Press `ก่อนเข้าศูนย์`. The app turns off every switch, brings back the car's bottom bar, restores the Favorite button setting and the floating windows setting, then tells you what you must still do yourself. After you get the car back, press `กลับมาใช้` (Use again). Everything goes back to how it was
- **Limits:** The app itself stays in the car. If you also want to remove the app, remove it yourself after pressing `ก่อนเข้าศูนย์`

![The ระบบ tab: เลือก Wi-Fi (Choose Wi-Fi) and ก่อนเข้าศูนย์ / กลับมาใช้](media/feat-wifi-service.jpg)


## Features that use an API (developer version)

- **What it does:** This group of features must call outside services that cost money, so they exist only in the version that the developer uses. The version downloaded from this website does not have them yet, and you cannot enter your own API key yet
- **TomTom:**
  - Blue route line and traffic jam colours on the driver's screen map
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
- **Limits:** All other features on this page work in the general version without an API key

---

Tested on one Omoda C5 Ultimate car only. Other car models or other software versions may not be the same
