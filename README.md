# Shadow Music

## Compilare da un altro PC mantenendo la firma

Il progetto usa la chiave originale per firmare sia gli APK debug sia quelli
release. Il certificato corrisponde all'APK `release/ShadowMusic_nuova_v1.0.1.apk`.
Questo permette di aggiornare l'app firmata con quella chiave senza disinstallarla.

La chiave privata e' esclusa da Git: il solo push/pull non la trasferisce.

1. Fai commit e push delle modifiche al progetto e pull sull'altro PC.
2. Dal PC di origine copia **`signing/original-debug.keystore`**, tramite un
   canale privato (ad esempio una chiavetta USB), nello stesso percorso relativo
   del progetto sull'altro PC. Crea la cartella `signing` se manca.
3. Apri il progetto in Android Studio e sincronizza Gradle. L'SDK Android deve
   essere configurato per quel PC; `local.properties` resta locale.
4. Compila normalmente da Android Studio oppure dalla radice del progetto:

   ```powershell
   .\gradlew.bat assembleRelease
   ```

L'APK si trova in `app/build/outputs/apk/release/app-release.apk`.
Anche `assembleDebug` usa la stessa chiave. Se la chiave manca, Gradle mostra un
errore esplicito, per evitare di produrre un APK con una firma diversa.
Non occorre sostituire la chiave globale `.android/debug.keystore` dell'altro PC.

Conserva una copia privata di backup di `signing/original-debug.keystore`:
non crearne un'altra e non aggiungerla al repository.
Alias e password sono quelli standard della chiave debug originale, gia'
configurati in Gradle; questa configurazione mantiene la compatibilita' con gli
APK attuali per installazione diretta. La pubblicazione su Google Play richiede
una configurazione di firma di produzione dedicata.

Per controllare la firma usata da Gradle:

```powershell
.\gradlew.bat :app:signingReport
```

L'impronta SHA-256 attesa per debug e release e':

```text
E8:0B:1C:8A:BD:F8:FC:C4:46:D1:12:AF:2C:3F:15:83:08:52:1F:0F:26:28:06:C3:B8:D1:CF:0B:91:C6:AC:BA
```

Se sul telefono e' stata installata una build firmata con un'altra chiave,
questa configurazione non puo' aggiornarla: occorre la chiave di quella build,
oppure disinstallarla (salvando prima gli eventuali dati). Per gli aggiornamenti
successivi aumenta anche `versionCode` in `app/build.gradle.kts`.
