# FE Video Support

Standalone Android app (Kotlin) that reproduces the Field Engineer video-support flow from BSNL IntelliField:

**Login (captcha → OTP) → Home (presence + supervisors) → Ring / wait for approval → mediasoup video call.**

The backend is unchanged. HTTP bodies, Socket.IO event names/payloads, and Notification WebSocket text frames match the original protocol.

## Configuration

On first launch, tap **Configure Server** on the login screen and enter:

- `API_URL` (e.g. `https://your-server/`)
- `APP_VERSION_ID`
- `PASSWORD_SALT`
- `TRUST_ALL_CERTS`

Tap **Save & Continue**. Values are stored on-device and used for all HTTP / Socket.IO / WebSocket calls. You can reopen Configure Server anytime before login.

Optional defaults still come from `local.properties` (BuildConfig) if you prefer:

```properties
sdk.dir=...
API_URL=https://example.com/
APP_VERSION_ID=2.0.32
PASSWORD_SALT=CHANGE_ME
TRUST_ALL_CERTS=true
```

Derived automatically from the saved `API_URL` host:

| Constant | Value |
|---|---|
| Presence Socket.IO | `http://HOST:3002` path `/presence` |
| Meeting Socket.IO | `wss://HOST` path `/socket.io` |
| Notification WS | `wss://HOST/NotificationServer/NotificationEndpoint` |

`APP_ID` is fixed to `1001`. Cleartext is allowed only for that host (presence on `:3002`). Trust-all TLS is gated by `TRUST_ALL_CERTS` — replace with certificate pinning before production.

## Build

```bash
./gradlew :app:assembleDebug
```

Open in Android Studio and sync Gradle. minSdk 31, target/compileSdk 36.

## End-to-end flow

1. **Login** — captcha image bound to a persisted `deviceId`, SHA-512 password with salt, `send/otp`, then `login` with OTP. Session token is stored under EncryptedSharedPreferences key `password` (as `j_password` later).
2. **Home** — connects presence socket, registers user, loads online users. **Request Support** loads `fe/supervisor` and shows a bottom sheet with online dots.
3. **Ring** — `fe/support-request`, non-cancelable ringing UI + ringtone, Notification WS `LOGIN$user$notificationServerurl$token`. Approval (`meetingId`) opens the call; decline toasts “Call is rejected”.
4. **Cancel / miss** — Cancel → `supervisor/support-request/cancel`. 60s timeout → `…/missed` + “SU is not picking up the call”.
5. **Call** — mediasoup over meeting Socket.IO: check/join room, send+recv transports, produce camera/mic (rotated to 0), consume remote A/V and screen share. Leave is idempotent.

## Test checklist

1. Login with captcha + OTP  
2. Supervisor list loads  
3. Request → ringing UI + sound  
4. Supervisor approves on web → app auto-joins; two-way audio and video  
5. Supervisor declines → “Call is rejected”  
6. Cancel → cancel API called  
7. 60 s no answer → missed API called  
8. Supervisor ends the meeting → app leaves cleanly  
9. Web invite via presence → Join works  

## Project layout

```
app/src/main/java/com/nexusapps/videocallmoick/
  config/ServerConfig.kt
  net/UnsafeOkHttp.kt, ApiService.kt, models/
  auth/SessionStore, Login*, Otp*
  home/HomeActivity, SupervisorAdapter
  socket/SocketFactory, Presence*, Notification*, Meeting*
  call/WebRtcManager, CallActivity
  util/LocationHelper, PasswordHasher, DeviceIdFactory
```

## Notes

- No auth headers on `/FFAWebService/*`.
- Out of scope: jobs, surveys, attendance, Room DB, live tracking, SU login, forgot password, security-question setup UI, screen-share *sending*, recording, raise-hand.
- Bundled `res/raw/call_ringing.wav` is a simple placeholder tone; replace with the production ringtone if desired.
