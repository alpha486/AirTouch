# AirTouch Pixel — Controllo Hands-Free Intelligente (Pixel 10 Pro)

## Metodo rapido SOLO dal tuo Pixel 10 Pro (senza PC)
Questo progetto contiene già il file `.github/workflows/build-apk.yml` che scarica i modelli MediaPipe e compila l'APK pronto da installare sul telefono:

1. Estrai lo ZIP in una cartella sul Pixel.
2. Apri [github.com](https://github.com) dal browser del Pixel e crea un nuovo repository (anche privato).
3. Carica i file estratti (inclusa la cartella `.github/workflows/build-apk.yml`).
4. Apri la scheda **Actions** -> **Compila APK AirTouch Pixel** -> **Run workflow**.
5. Dopo circa 3 minuti scarica l'artefatto **AirTouchPixel-APK**, estrai `app-debug.apk` e toccalo per installare.
6. Su Android 16+: vai in **Impostazioni -> App -> AirTouch Pixel -> tre puntini -> Consenti impostazioni limitate**, poi attiva Fotocamera, Overlay e Accessibilità dall'app.

## Alternativa con PC e Android Studio
Se preferisci compilare in locale su PC:

```bash
mkdir -p app/src/main/assets

curl -L -o app/src/main/assets/hand_landmarker.task \
  "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task"

curl -L -o app/src/main/assets/face_landmarker.task \
  "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task"

./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
