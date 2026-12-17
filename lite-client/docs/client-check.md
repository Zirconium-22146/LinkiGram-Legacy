# Client integration — compile and host tests only

`app/src/clientCheck` connects platform Views to the single TDLib receiver. It
has a different application ID, no API credentials, no network permission and no
JNI payload. It is not a working Telegram APK. No user input is requested in
this variant. The default debug and JNI probe don't package this source set.

Run in the independent `lite-client` project on Actions:

```sh
bash ./gradlew :transport:checkProxyStartup :app:compileClientCheckJavaWithJavac
```

The controller holds only application context during startup. Rotation retains
the controller, selection and per-chat drafts, but not the login form. A pending
send locks only that chat's draft until TDLib confirms delivery; a local
`sendMessage` result alone does not clear it. Delivery updates are matched to the
local message ID, including updates that arrive before the request reply. A
failure preserves the draft for retry. Late history
pages cannot replace edits or restore messages deleted during the fetch. Opening
and closing chats is sent through the same TDLib receiver so group and channel
updates follow the selected conversation. The main chat list stops loading on
TDLib's end-of-list response; request errors remain visible above the list. Finishing
the activity closes the loop asynchronously. A clean restart uses the Lite-only
TDLib data directory. A random 32-byte database key lives alongside the data in
private no-backup storage. This protects the database file in isolation, not an
attacker with access to the entire app sandbox. Missing or damaged keys for an
existing database fail startup. No account or key is imported from Legacy.

Before enabling live builds: verify both native payloads and guard on devices,
configure the application's own Telegram API identity outside source control,
test the mandatory route without account input, then check phone/code/2FA,
restoration and real chat traffic. Never put a user login code, password or
session into a build variable. Host tests use simulated TDLib events.

## Interface smoke test on Android 5.1

The offline demo and client integration share the Legacy-inspired chat panel.
It uses recycled platform list rows, initials instead of downloaded avatars,
and a simple chat background instead of animated wallpaper. Search only covers
loaded chat titles and previews; it does not fetch results from Telegram.

On the Meizu M3 Note, check the side menu, search and reset, loading more chats
and older messages, fast scrolling, draft retention when switching chats, and
the keyboard in portrait and landscape. This does not test TDLib or the route.
For the later JNI probe, record the firmware ABI (e.g. `adb shell getprop
ro.product.cpu.abilist`) and test the other ABI separately if needed.
