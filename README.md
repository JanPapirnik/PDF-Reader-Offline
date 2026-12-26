# PDF Reader

A simple offline PDF reader for Android 10 and newer. No ads, no internet, no permissions.

- zoom, jump to page, remembers the last page, night reading
- save to Downloads, share and delete
- password-protected PDFs (Android 15+)
- open files from other apps
- English and Czech, following the phone language

---

# PDF Čtečka

Jednoduchá offline čtečka PDF pro Android 10 a novější. Bez reklam, bez internetu, bez oprávnění.

- zoom, skok na stranu, paměť poslední strany, noční čtení
- ukládání do složky Stažené, sdílení a mazání
- PDF chráněná heslem (Android 15+)
- otevření souborů z jiných aplikací

## Download / Stáhnout

| | APK | Popis / Description |
|---|---|---|
| **CZECH** | [PDF-Reader-CZECH-1.2.apk](CZECH/PDF-Reader-CZECH-1.2.apk) | [Česká verze](CZECH/README.md) |
| **ANG** | [PDF-Reader-ANG-1.3.apk](ANG/PDF-Reader-ANG-1.3.apk) | [English version](ANG/README.md) |

## Sestavení / Build

JDK 17+, Android SDK 35, Gradle 8.9+: `gradle assembleRelease`

Pro podepsané APK vytvořte v kořeni `keystore.properties` / for a signed APK create `keystore.properties` in the root:

```
storeFile=cesta/k/klici.keystore
storePassword=...
keyAlias=...
keyPassword=...
```
