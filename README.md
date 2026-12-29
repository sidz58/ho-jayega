# Ho Jayega (हो जाएगा)

**The to-do list that empties itself.** An Android agent that gets everyday tasks done in Hinglish, English and 10 Indian languages (Hindi, Bengali, Gujarati, Kannada, Malayalam, Marathi, Odia, Punjabi, Tamil and Telugu; most are not yet checked by a speaker). It remembers what you put off, then goes through it with you: it makes the calls, sends the messages and sets the alarms, and helps you start on what only you can do.

Built for the Sarvam Year-End Hackathon, Resolution 5: *Stop Procrastinating*.

**[Download the APK](https://github.com/sidz58/ho-jayega/releases/latest)** · [How to install](#install)

## "Nipta do"

> You: "Sab nipta do."
> App: "3 काम pending हैं। एक एक करके निपटाते हैं।"

It goes through what is overdue or undated, up to five at a time, overdue ones first. A to-do set for later, even later today ("kal gym jaana hai"), is only saved, with a reminder. Prism decides who can do each one:

| Who can do it | Example | What happens |
|---|---|---|
| The app | "Mummy ko call" | Does it. Calls and messages wait for your tap. After a call it asks "बात हो गई?" before ticking it off |
| The app, with a detail from you | "Doctor ko call" | Asks one question, and the microphone opens for your answer |
| Only you, at home | Studying, chores | Suggests an easy first step and a time that suits the task ("बस किताब खोल लीजिए। 25 मिनट करें?"), counts down, and asks how it went. You can also say "bas 10 minute" |
| Only you, outside | Gym, groceries | Asks "अभी निकल रहे हैं?" and sends a reminder later to ask how it went |
| Not sure | | Asks you |

Say or tap **Done**, **Later**, **Skip** or **Stop** at any time. "Kal subah karunga" moves the to-do to tomorrow morning. If you have moved something three times, the first step and the time get smaller, and you can drop it.

Start it by voice, with the **Nipta do** button, or with **Do it with me** on a reminder. It never starts by itself.

## Jhalak: your to-dos as reels

The **Jhalak** tab turns every to-do that is due into a full-screen reel. Future You says one line about it, in your own voice if you recorded it, over an animation that fits: study pages, coins for a bill, speed lines for the gym.

- **Double-tap** or **Do it now** starts "Nipta do" on that to-do, and the reels come back afterwards. Swipe up to skip. **Later** moves it to tomorrow, and **Done** ticks it off. A single tap turns the sound on or off.
- The next two reels are made while you watch, so a swipe does not have to wait.
- Unlike other feeds, it ends. The plain list is one tap away, at the top right.
- The animations are drawn by the app. They are not AI video.

## Future You calls

Your future self phones about what you keep putting off, in your own voice, and remembers the excuse you gave last time: it brings that up once, in other words. Its voice starts playing while the rest is still being made. You can argue. When you give in (**OK, do it**), "Nipta do" starts on that to-do, and if it gets done, Future You says thank you.

- Record your voice once under **Settings > Future You calls**, or paste the ID (`svc-…`) of a voice you already saved in Sarvam. A pasted voice is never deleted from Sarvam by the app. Without it, the call uses a standard Bulbul voice and says so.
- Start it with **Future You** on the home screen. It rings by itself only if you switch on **Ring me automatically**: when the reminder comes due for a to-do you gave an excuse for, or moved twice.
- The screen always says it is an AI. Calls, messages and deletions still need your tap. Only record your own voice.

## What you can ask

| Say | What happens |
|---|---|
| "Sab nipta do" | Goes through what is pending, as above |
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
| Saaras (`saaras:v4`) | Live speech to text, including mixed Hindi and English. It also notices when you stop talking | `SarvamClient.live`, `Listener` |
| Sarvam 105B (`sarvam-105b`) | Planning and tool calling, first steps with a fitting time, turning "kal subah" into a time, and writing each reel's line and choosing its scene | `SarvamClient.chat`, `AgentLoop`, `NiptaRound`, `Reels` |
| Prism (`sarvam-prism`) | Sorting to-dos by who can do them, understanding your answer to a question, judging whether a tap needs your approval, and noticing that you paused mid-sentence | `SarvamClient.choose`, `SarvamClient.yesProbability`, `NiptaRound`, `SafetyGate` |
| Instant voice cloning | Speaking as Future You in your own voice, on calls and in reels | `SarvamClient.createVoice`, `streamAs`, `speakAs`, `Player` |
| Document AI | Reading bills and notices | `SarvamClient.extract`, `BillReader` |
| Bulbul (`bulbul:v4-flash`) | Speaking the reply in 11 languages | `SarvamClient.speak`, `Language` |
| Mayura (`mayura:v1`) | Translating the app's own questions into your language | `SarvamClient.translate` |

## How it works

```
voice / text / photo -> Saaras or Document AI -> Sarvam 105B picks a tool -> phone does it -> Bulbul replies
                                                        ^                        |
                                                        '---- result or new screen
```

Tap the microphone and talk. Your words appear as you speak, and the request is sent when you stop. If the live connection fails, the whole recording is sent instead. When the app asks you something, the microphone opens by itself once the voice has finished.

**Hands-free:** switch on the wake-up name in Settings, then say "Hey Jaya", wait for the short vibration, and speak. Over other apps a small bubble shows your words, the progress and the reply. It needs phone control to be on. Press **Teach** and say the name ten times, so the app learns your voice. You can also pick Hey Buddy, Hey Genie or Hey Jarvis. The name is recognised on the phone with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), not by a Sarvam product.

Built-in Android actions are used first because they are fast and reliable. For other apps, an accessibility service turns the screen into numbered text, such as `[3] button "Add"`, and the model chooses what to tap.

The home screen's microphone button shows what the agent is doing. It breathes when idle, ripples with your voice while listening, swirls while thinking, and moves with Bulbul's voice while speaking. It is drawn in Jetpack Compose (`VoiceOrb`), and stays still if Android's animations are turned off. The app has light and dark themes.

## Safety

- Calls, WhatsApp messages and deletions through the agent always need your approval. The card shows exactly what will happen.
- The agent never pays or places orders, and it does not operate banking, UPI or system settings apps.
- For other taps, fixed rules run first. Prism can add an approval step but cannot remove one, and if Prism is unavailable the app asks you.
- Password fields are never read.
- Text from screens, documents and shared messages is marked as data, so instructions hidden in it should not be followed. If the model were fooled, the rules above would still apply.
- A bubble floats over other apps while a task runs. Tap it to stop.
- Spoken answers can move or finish a to-do, but never approve a call, a message or a deletion.

**Privacy:** if you record your voice for Future You, that clip is sent to Sarvam and stored there as a voice until you press **Delete**. Opening Jhalak sends the to-dos shown there, and the excuses you gave for them, to write and speak the reels. Your voice clips, requests, pending to-dos, scanned documents and, during a task, the text on screen are sent to Sarvam. Matching contact names and the last three digits of their numbers are sent too; full numbers stay on the phone unless they appear on a screen being read. The wake-up name is off by default. While it is on, the phone listens for the name itself and sends nothing until it hears it. After that, or if it mishears the name, up to 28 seconds of speech go to Sarvam. The microphone also opens after the app asks a question, but only while you can see the app or its bubble. It lets go of the microphone while the phone is locked and during calls. Your API key is encrypted with Android Keystore.

## Install

**You need:** a phone with Android 11 or newer, and a Sarvam API key. The app comes without a key, because this repo and the APK are public. Create one at https://indus.sarvam.ai/key-management.

### Option A: install the APK (quickest)

1. On the phone, open the [latest release](https://github.com/sidz58/ho-jayega/releases/latest) and download the `.apk` file.
2. Open the downloaded file. If Android says your browser may not install unknown apps, tap **Settings**, switch on **Allow from this source**, and go back.
3. Tap **Install**. The app is not from the Play Store, so Play Protect may warn you. Tap **More details**, then **Install anyway**.
4. On a Samsung phone, if the install is blocked, turn off **Settings > Security and privacy > Auto Blocker** and open the file again. You can turn it back on afterwards.
5. Continue with [First start](#first-start).

### Option B: build it fresh from the source

1. Install [Android Studio](https://developer.android.com/studio) and [Git](https://git-scm.com/downloads).
2. Get the code:
   ```
   git clone https://github.com/sidz58/ho-jayega.git
   ```
3. In Android Studio, choose **Open** and pick the `ho-jayega` folder. Wait until the Gradle sync at the bottom has finished. The first time takes several minutes.
4. On the phone, open **Settings > About phone** (on Samsung, then **Software information**) and tap **Build number** seven times. Then switch on **USB debugging** in **Developer options**.
5. Connect the phone by USB and accept the question on its screen.
6. Pick your phone at the top of Android Studio and press **Run** (the green triangle).

To build from a terminal instead, point `JAVA_HOME` to JDK 17 or newer, and `ANDROID_HOME` to your Android SDK:
```
./gradlew installDebug       # builds it and installs it on the connected phone
./gradlew assembleRelease    # only builds app/build/outputs/apk/release/app-release.apk
```
On Windows, use `gradlew.bat` instead of `./gradlew`.

### First start

1. The app opens on **Settings**. Paste your key, press **Save key**, then **Test connection**. The test costs about ₹1 to ₹2 of Sarvam credit.
2. Under **Permissions**, press **Allow** and accept the questions.
3. Press **Accessibility** and switch on **Ho Jayega**. This lets it press Send in WhatsApp and use other apps for you. Without it, to-dos, reminders, Jhalak and Future You calls still work.
4. If Android says the setting is restricted or it is greyed out, go back to the app and press **App info**, tap the three dots at the top right, and choose **Allow restricted settings**. Then repeat step 3.

### Try it in two minutes

1. On **Home**, tap the microphone and say "Doodh lana to-do list me daal do". Add "Chapter 3 padhna" the same way.
2. Open **Jhalak**, swipe through the reels and double-tap one.
3. On **Home**, press **Nipta do**, or **Future You** to get a call.
4. Optional: record your voice under **Settings > Future You calls**, so that Future You sounds like you.

If you force-stop the app, Android turns phone control off, so switch it on again.

## Tests

```
./gradlew testDebugUnitTest            # no phone needed
./gradlew connectedDebugAndroidTest    # emulator with Google apps; no API key needed
```

The on-device tests use scripted model replies and a fake Sarvam server, and operate the real Clock and Contacts apps. Use an emulator, because they set an alarm, turn on phone control and place a pretend call. The "Nipta do" tests empty the to-do list, so they skip real phones.

## Limits

- Operating other apps depends on how well they label their buttons, so it is less reliable than the built-in actions.
- Android does not tell apps whether a call was answered, so the app asks.
- Voice requests can be up to 28 seconds long.
- After a restart, open the app once to switch the wake-up name back on. Android does not allow it earlier.
- Reminders can arrive a few minutes late, because Android groups them to save battery.
- Android hides permission prompts and some secure pages from the agent, so you handle those yourself.

## Credits

Icons are from [Lucide](https://lucide.dev).
