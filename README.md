# Nirala Voice Studio (Android + ElevenLabs)

यह project आपके दिए हुए `nirala_voice_studio_final.html` का Android app रूपांतरण है। पुराने HTML में browser `SpeechSynthesis` demo था और clone button केवल fake progress दिखाता था। इस version में real ElevenLabs API calls backend से होती हैं।

## Features
- Android WebView app (Kotlin), Android 6.0+ (minSdk 23)
- Hindi/English-capable voice list from your ElevenLabs account
- Real TTS, MP3 playback and download
- Stability, similarity, speed and style settings
- Long-text endpoint (splits text into chunks and concatenates returned MP3 streams)
- Voice Lab uploads a sample to ElevenLabs Instant Voice Clone API
- Local generation history
- GitHub Actions debug APK build

## Important: API key security
**Never put your ElevenLabs API key in the HTML, Android app, GitHub repository, or a screenshot.**
The key belongs only in your backend host's environment variables as `ELEVENLABS_API_KEY`.

## Step 1 — Deploy backend (Render)
1. Upload this complete project to your GitHub repository `AI-Voice-Studio`.
2. In Render, create a new **Web Service** and connect that repository.
3. Set Root Directory to `backend`.
4. Build command: `pip install -r requirements.txt`
5. Start command: `uvicorn main:app --host 0.0.0.0 --port $PORT`
6. Add Environment Variable: `ELEVENLABS_API_KEY` = your private ElevenLabs API key.
7. Deploy. Test `https://YOUR-SERVICE.onrender.com/health`. It should return `status: ok` and `api_key_configured: true`.

You can also use the included `backend/render.yaml` as a Render Blueprint. Do not commit your API key.

## Step 2 — Configure Android app
1. Open `app/src/main/assets/index.html`.
2. In the app, open Settings and enter your Render backend URL, for example `https://your-service.onrender.com`.
3. Tap Save & Test Connection. Then open Studio and tap Refresh Voices.

## Step 3 — Build APK on GitHub using Android phone
1. Extract this ZIP on your phone.
2. Upload all files and folders to your existing `AI-Voice-Studio` GitHub repository. Keep folder structure.
3. Ensure `.github/workflows/build.yml` is uploaded.
4. Open GitHub → your repository → Actions.
5. Select **Nirala Voice Studio APK Build** → Run workflow (or push to main).
6. Open the successful run → Artifacts → download `Nirala-Voice-Studio-debug-APK`.
7. Extract the artifact ZIP and install `app-debug.apk`. Allow install from that source if Android asks.

## API notes / limitations
- ElevenLabs Free currently includes TTS API credits, but Instant Voice Cloning is a paid-plan feature. The Voice Lab clone action will return the provider's plan error on Free.
- Free-plan output is for personal, non-commercial use and requires attribution according to ElevenLabs plan terms. Check current terms before publishing/monetizing.
- Voice cloning should only be used for your own voice or with the speaker's explicit permission.
- Long scripts are sent in multiple requests. Output is concatenated MP3 data; check playback on your target player. Large scripts consume more credits and may hit provider/account limits.
- The Android app is a WebView wrapper. TTS and cloning require an internet connection and your deployed backend.
- This starter uses an open CORS policy because the Android WebView loads a local asset. If you later host a web frontend, restrict CORS to that domain.
- No APK has been built or tested in this environment. GitHub Actions is the build and verification step.

## Original HTML review
The uploaded HTML used `speechSynthesis` for speech, downloaded TXT rather than MP3, and simulated cloning with a timer/localStorage. Those demo behaviors have been replaced by API-backed requests in this project.
