# PDF Čtečka

Jednoduchá offline čtečka PDF pro Android 10 a novější. Bez reklam, bez internetu, bez oprávnění.

- zoom, skok na stranu, paměť poslední strany, noční čtení
- ukládání do složky Stažené, sdílení a mazání
- PDF chráněná heslem (Android 15+)
- otevření souborů z jiných aplikací

**Download / Stáhnout APK:** [Releases](https://github.com/JanPapirnik/PDF-Reader-Offline/releases)

## Sestavení / Build

JDK 17+, Android SDK 35, Gradle 8.9+: `gradle assembleRelease`

Pro podepsané APK vytvořte v kořeni `keystore.properties` / for a signed APK create `keystore.properties` in the root:

```
storeFile=cesta/k/klici.keystore
storePassword=...
keyAlias=...
keyPassword=...
```
