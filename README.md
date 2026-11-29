# Inventory – Android stock request app (Odoo 18 Community)

The Android version of the Windows **Stock Request App**. It has the same features and the same Odoo logic,
with a Vyapar-style mobile UI: blue header, dashboard cards, round quick-link icons, transaction cards with
coloured status chips, a big red action button, and bottom tabs.

**It works together with the Windows app.** Both read and write the same normal Odoo internal transfers with
the same markers, so an outlet can request from a phone while the store issues from the Windows PC, or the
other way round:

| Step | Odoo record (same as Windows) |
|---|---|
| Request | Transfer Central Store → Transit, draft, origin `SR/<shop id>/<shop name>`. Sent = `|SENT@<UTC time>` at the end |
| Mark as To Do | Odoo *Mark as To Do* (`action_confirm`) – shop can't edit any more |
| Issue (one trip) | Transfer validated with the loaded qty. Short → Odoo **backorder** (keep balance) or cancelled (close short) |
| Delivery | Transfer Transit → Shop, origin `SRR/<shop id>/<issued ref>/R<vehicle run>` |
| Receive | That transfer validated when the shop taps **Accept** |
| Issue without request | Request created by the store with note *Issued by store without request* (never LATE) |

Only products with **Shop Product** ticked are shown (found by its label, like on Windows).

## Screens

**Outlet phone** (bottom tabs: Home · Requests · Items · Menu)
- **Home**: pending request (Draft / Sent), deliveries to receive, quick links, recent requests, red **+ New Request** button.
- **Request**: required date (tomorrow, or the day after tomorrow after the 21:00 cut-off, with a LATE warning),
  ★ Load favourites, Repeat last request, scan (hardware scanner, keyboard or **phone camera**), Categories / search.
  Tap a line → pop-up with the unit, quantity (0 removes) and ★ Favourite. **Submit to store** → Review → print / **Confirm and send**.
  It stays editable until the store marks it To Do. One pending request per shop: if another phone or PC already
  has one, you get *Add my lines to it*.
- **My requests**: status chips, tap a request to see requested / delivered / received / short per product.
- **Favourites** (Items tab): *My order* (Top / Up / Down / Bottom), *By category*, *Fast moving* (last 30 days from Odoo),
  default quantities, **Load ALL into request**, Export / Import (⋮ menu).
- **Receive**: deliveries of the last 7 days, check, **Accept**.
- **Reports**: my requests, requested vs delivered, shortage report.

**Central store phone / tablet** (bottom tabs: Home · Issue · Production · Menu)
- **Home**: NEW / To Do / balances / LATE counts, deliveries still on vehicles.
- **Issue**: choose **vehicle run 1/2/3**, load requests (NEW blue, LATE orange, *balance – next trip*),
  **Mark all NEW as To Do**. Open a shop: scan items (each scan adds the Qty, or "scan asks qty"), type issued
  quantities (green = full, yellow = short, orange = more / extra), **Issued = To deliver (all)**, **Find / add product**
  (asks to add non-requested items as extras). **Validate** → if short: *Keep balance for next trip* or *Close request short*.
  Then the delivery slip prints for the driver. *Close balance* cancels an open balance later.
  **Issue without request** (bottom button) asks for the shop first.
- **Production**: date range → departments with totals, warning for requests not yet To Do (*Mark all as To Do*),
  print the **A4 sheet** (page per department, column per shop + TOTAL) or **80mm slips** (slip per department).
- **Reports**: shop-wise, total-wise, product × shop matrix, issue requested vs issued (shop-wise / total),
  **driver dispatch note** per vehicle run (driver and vehicle optional), **shortage report** (Req / Deliv / Recv /
  Transit / ToDel / Short, trip times, "only lines with shortage / pending").

**Every Print button offers:** Preview · 80mm thermal (Bluetooth) · A4 printer / PDF · 80mm PDF · Share as text (WhatsApp…).

## Build the APK

The code has not been compiled yet. If the first build shows an error, send me the error text from the
*Build* window and I'll fix it.

### Option A – Android Studio (on your Windows PC)
1. Install **Android Studio** (developer.android.com/studio), open it once and let it install the Android SDK.
2. **File → Open** → choose this `Inventory` folder. Wait until *Gradle sync* finishes (first time: several minutes, it downloads libraries).
   If Android Studio offers to upgrade the Gradle plugin, you can accept.
3. **Build → Build App Bundle(s) / APK(s) → Build APK(s)**. Click *locate* in the message:
   `app\build\outputs\apk\release\Inventory_v1.0.<n>_release.apk` (or `debug`).
   For a release APK use the *Gradle* panel → `app → Tasks → build → assembleRelease`, or in the Terminal: `gradlew assembleRelease`.
4. Copy the APK to the phone (WhatsApp to yourself, USB or Google Drive), open it and allow *Install unknown apps* once.

### Option B – no Android Studio: GitHub builds it
Push this folder to a **private** GitHub repository → *Actions* → **Build APK** → *Run workflow*. When it finishes,
download *Inventory-apk* from the run's *Artifacts*.

### Versions
Like the Windows app: `version.txt` holds major.minor (`1.0`), and `build_number.txt` goes up by one on every APK
build, giving **1.0.1, 1.0.2…**. It shows in Menu → **About** (with the build date and *Developed by: HASEEB KAKKODI*)
and in the APK file name. Android only installs an update over the old app when the build number is higher, so don't
delete `build_number.txt`.

### Signing (important before giving the app to all outlets)
Without setup the APK is signed with Android Studio's **debug key**. That's fine for testing, but updates only install
over the old app when they're signed with the same key, and each PC has a different debug key. Create your own key once:
*Build → Generate Signed App Bundle / APK → APK → Create new…*, then put a `keystore.properties` file next to `version.txt`:
```
storeFile=inventory.jks
storePassword=...
keyAlias=inventory
keyPassword=...
```
Keep the `.jks` file and passwords safe (not in GitHub). Every later build is then signed with your key.

## First start on a phone
1. Sign in: Odoo URL (`https://…`, HTTPS only), database, user, **API key** (Odoo → Preferences → Account Security).
   *Stay signed in* keeps the key encrypted by the phone's Android Keystore. **Menu → Sign out** removes it.
2. **Menu → Settings**:
   - *This phone is*: **Central store** or **Outlet**, and for an outlet **This phone's shop**.
   - Operation type, Central store location, Transit location (same choices as on Windows).
   - Tick the outlet locations, tap a name to rename how it prints. **Use the same shop names as on the Windows PCs**,
     because the name is part of the request's origin.
   - Department level, company name for prints, cut-off time (21:00), text size.
3. **Menu → Printer settings**: pair the 80mm printer in Android Bluetooth settings first, then pick it here.
   *Text* mode is fast (English only); choose **Image** if product names are Arabic. 58mm printers: choose 58mm.
   Press **Test thermal print**.

## Differences from the Windows app
- **Printing:** the thermal printer is reached directly over Bluetooth (ESC/POS text or image, cut after each slip).
  A4 and PDF go through Android's print screen (any Wi-Fi printer, or *Save as PDF*).
- **Scanning:** a Bluetooth / USB barcode scanner works like on Windows (types the code + Enter). Also, the camera icon
  in every scan box uses the phone camera (Google Play services).
- **Favourites** are stored on the phone per shop. Export / Import uses a JSON file; it may not read the Windows export file.
- **Text size:** Settings → Text size (instead of Ctrl + / Ctrl −).
- **LATE** is calculated from the time the request was *sent* (on Windows: created). Normally that's the same evening.

## Security notes
- HTTPS only (plain `http://` is blocked). The API key is never stored as plain text.
- The app hides screens by phone mode, but **real security is Odoo's user rights**. Give each person their own Odoo user
  with *Inventory / User* rights, and their own API key, so you can revoke one lost phone without touching the others.
- If a phone is lost: delete that user's API key in Odoo. The app then can't sign in any more.

## Project layout
```
app/src/main/java/com/haseeb/inventory/
  data/   OdooClient (JSON-RPC), Settings (+ Keystore), Models, StockService (= Windows services.py)
  print/  Reports (all printouts), Render (A4/80mm HTML, ESC/POS text + image), Printer (Bluetooth, Android print, share)
  ui/     AppViewModel, AppRoot (login, home, menu, about), Components, theme, screens/ (outlet, store, setup)
```
