# Thunai (துணை)

**A warm, voice-first Android companion in Tamil for people aged 35 to 70 with weak eyes or weak ears.**
Thunai means "companion". It reads things out, writes down what people say, and protects older users from scam messages and risky UPI payments, always in respectful everyday Tamil.

Built for **ATLAS Hackathon 2026: Prompt to Product** (topic TC3, Accessible Everything).

## What it does (v0.1)

- **Tap anywhere and speak.** The whole home screen is one button. Every reply is spoken aloud *and* shown in big text, always in respectful Tamil (சொல்லுங்க, பண்ணுங்க), keeping the English words Tamil people really use (phone, message, OTP, bill).
- **Eyes, ears or both.** Setup asks what is hard for the user. In ears mode, replies come as big text and vibration.
- **Scam Shield.** Share any SMS or WhatsApp message to Thunai for a verdict with three plain reasons, or let it watch incoming notifications and warn about likely frauds.
- **Payment Guard.** An accessibility service that reads only UPI apps and warns on the UPI PIN screen when money is about to leave.
- **Read a photo.** Bills, letters and medicine labels: only what matters (amount, last date, late fine). It never gives medical advice.
- **Live captions** in Tamil, with scroll-back.
- **Family helper.** A family member sets up the permissions; one tap sends any message or answer to family on WhatsApp.

## Status

v0.1 compiles, passes Android Lint with no errors and passes its unit tests, but it has **not yet been tested widely on real phones**.
Not built yet: sound alerts (cooker whistle, doorbell), Token Watch and Sarvam voices.

## Build

Needs JDK 17 or newer and the Android SDK (platform 35).

```
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # unit tests
```

On macOS or Linux, run `chmod +x gradlew` first if `./gradlew` says permission denied.

## AI key and privacy

Thunai uses DeepSeek V4.1 Flash through [AICredits](https://aicredits.in) (OpenAI-compatible API).
**No key is stored in this repository.** The key is typed into the app's Family helper screen and stored encrypted with the Android Keystore.
Notifications and UPI screens are checked on the phone; text is sent to the AI only when the user asks for a check.

On Android 13 and newer, sideloaded apps need *App info → ⋮ → Allow restricted settings* before Payment Guard can be turned on.

## Documents

- [Problem understanding and solution (PDF)](docs/Thunai-Problem-Understanding-and-Solution.pdf)
- [Wireframes (PDF)](docs/Thunai-wireframes.pdf)
- [Pitch video (MP4)](docs/Thunai-pitch-video.mp4)

## License

MIT, see [LICENSE](LICENSE).
