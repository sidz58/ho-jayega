# Ho Jayega (हो जाएगा)

An Android agent that gets everyday tasks done when you ask in Hindi, Hinglish or English. It sets alarms, sends WhatsApp messages, reads bills, remembers your to-dos, and can operate other apps for you.

Built for the Sarvam Year-End Hackathon, Resolution 5: *Stop Procrastinating*.

## What you can ask

| Say | What happens |
|---|---|
| "Kal subah 6 baje utha dena" | Sets the alarm |
| "Mummy ko WhatsApp karo ki main late ho jaunga" | Finds the contact, shows you the message, and sends it after you say yes |
| "Doodh lana to-do list me daal do" | Saves a to-do, with a reminder if you give a time |
| "Mera kya kya pending hai?" | Reads out your pending to-dos |
| Tap **Scan bill** | Reads the amount and due date, then adds a to-do and a reminder |
| Share a message to Ho Jayega, then "isko to-do me daal do" | Turns the shared message into a to-do |
| "Blinkit pe doodh cart me daal do" | Opens the app, searches, adds to cart, and stops before payment |

## Sarvam products used

| Product | Used for | Code |
|---|---|---|
| Saaras (`saaras:v4`) | Speech to text, including mixed Hindi and English | `SarvamClient.transcribe` |
| Sarvam 105B (`sarvam-105b`) | Planning and tool calling | `SarvamClient.chat`, `AgentLoop` |
| Prism (`sarvam-prism`) | Judging whether a tap needs your approval | `SarvamClient.yesProbability`, `SafetyGate` |
| Document AI | Reading bills and notices | `SarvamClient.extract`, `BillReader` |
| Bulbul (`bulbul:v4-flash`) | Speaking the reply | `SarvamClient.speak` |

## How it works

```
voice / text / photo -> Saaras or Document AI -> Sarvam 105B picks a tool -> phone does it -> Bulbul replies
                                                        ^                        |
                                                        '---- result or new screen
```

Built-in Android actions are used first because they are fast and reliable. For other apps, an accessibility service turns the screen into numbered text, such as `[3] button "Add"`, and the model chooses what to tap.

The home screen's microphone button shows what the agent is doing. It breathes when idle, ripples with your voice while listening, orbits while thinking, and moves with Bulbul's voice while speaking. It is drawn in Jetpack Compose (`VoiceOrb`), and stays still if Android's animations are turned off. The app has light and dark themes.

## Safety

- Calls, WhatsApp messages and deletions through the agent always need your approval. The card shows exactly what will happen.
- The agent never pays or places orders, and it does not operate banking, UPI or system settings apps.
- For other taps, fixed rules run first. Prism can add an approval step but cannot remove one, and if Prism is unavailable the app asks you.
- Password fields are never read.
- Text from screens, documents and shared messages is marked as data, so instructions hidden in it should not be followed. If the model were fooled, the rules above would still apply.
- A **Stop** button floats over other apps while a task runs.

**Privacy:** your voice clips, requests, pending to-dos, scanned documents and, during a task, the text on screen are sent to Sarvam. Matching contact names and the last three digits of their numbers are sent too; full numbers stay on the phone unless they appear on a screen being read. Your API key is encrypted with Android Keystore.

## Setup

You need an Android 11 or newer phone, and a Sarvam API key from https://indus.sarvam.ai/key-management.

1. Install Android Studio, clone this repo and open the folder.
2. Connect your phone with USB debugging on and press **Run**. From a terminal, use `./gradlew installDebug` with `JAVA_HOME` pointing to JDK 17 or newer.
3. In the app's **Settings** tab, paste your key and press **Test connection**. This costs about ₹1 to ₹2.
4. Allow the permissions.
5. Press **Accessibility** and turn on Ho Jayega. If it is greyed out, press **App info**, tap the three dots, and choose **Allow restricted settings**.

On Samsung phones, **Auto Blocker** (Settings > Security and privacy) may need to be off to install the app. If you force-stop the app, Android turns phone control off, so switch it on again.

## Tests

```
./gradlew testDebugUnitTest            # no phone needed
./gradlew connectedDebugAndroidTest    # emulator with Google apps; no API key needed
```

The on-device tests use scripted model replies and a fake Sarvam server, and operate the real Clock and Contacts apps. Use an emulator, because they set an alarm and turn on phone control.

## Limits

- Operating other apps depends on how well they label their buttons, so it is less reliable than the built-in actions.
- Voice requests can be up to 28 seconds long.
- Reminders can arrive a few minutes late, because Android groups them to save battery.
- Android hides permission prompts and some secure pages from the agent, so you handle those yourself.

## Credits

Icons are from [Lucide](https://lucide.dev). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
