> 🇨🇿 **Čeština** | 🇬🇧 [English version](README.en.md)

# ClipCraft — Android editor videa a MP3 (FFmpeg)

**ClipCraft** je čistá, rychlá a 100% offline Android aplikace postavená na **FFmpeg** pro úpravu vlastních videí z telefonu a MP3 souborů. Je navržená v moderním **Material 3** designu (světlý, tmavý i systémový motiv) s okamžitým přepínáním jazyka **CZ ↔ EN** přímo v aplikaci.

---

## Stažení a instalace (APK)

Nejnovější podepsané release APK si stáhneš přímo z GitHub Releases:

➡️ **[Stáhnout nejnovější ClipCraft APK](https://github.com/PatrikKM/ClipCraft/releases/latest)**

1. Stáhni soubor `ClipCraft-v2.3.0.apk` do telefonu.
2. Otevři stažený soubor a případně povol instalaci aplikací z neznámých zdrojů pro svůj prohlížeč / správce souborů.
3. Spusť **ClipCraft** — aplikace funguje zcela offline a nevyžaduje žádné účty ani připojení k internetu.

---

## Jak se stříhá

- **Klepnutí přímo DO VIDEA (nebo na zvukovou křivku u MP3):**
  - **1. dotyk** nastaví začátek výřezu (**Odsud vystřihnout**).
  - **2. dotyk** nastaví konec výřezu (**Podsud vystřihnout**).
- **Červeno-zelený posuvník a 2 samostatná táhla:**
  - **Zelená barva** = úseky, které **zůstanou**.
  - **Červená barva** = úseky, které se **vystřihnou**.
  - **Posuvník 1 (Ze začátku)** a **Posuvník 2 (Z konce)** dovolují přesné doladění obou hranic s živým náhledem snímku (u druhého posuvníku se zobrazuje i vzdálenost od konce).
  - Přepínačem **Vystřihnout červené** / **Ponechat jen výběr** si zvolíš, zda chceš vyhodit střed nebo oříznout kraje.

### 5 režimů z domovské obrazovky (plus Nápověda/README přímo v aplikaci přes ikonu `?`)
1. **Střih videa (MP4)** – vystřižení úseků, ořez a spojení více videí přes `FFmpeg` (`libx264` + `aac`, automatické srovnání SAR a letterbox podle prvního videa).
2. **Samostatný MP3 editor (MP3)** – vizuální křivka zvuku (včetně streamovaného vzorkování pro velké soubory), vystřižení úseků, ořez a spojení libovolných MP3 souborů přes `FFmpeg` (`libmp3lame`).
3. **Video + zvuk (MP3)** – střih videa s přidáním samostatné MP3 hudební stopy, posunem začátku, ořezem MP3, vyvážením hlasitosti originálu i hudby a možností ztlumení původního zvuku videa.
4. **Extraktor MP3 z videa (MP3)** – vytáhne zvuk z videí (celý nebo jen vybraný/sestříhaný úsek) a uloží ho jako MP3 do složky `Download`.
5. **AI střih (`EXPERIMENTÁLNÍ`, 100% offline / bez API)** – lokálně přes `FFmpeg` analyzuje ticho, černé snímky, zamrzlé záběry, expozici/barvy a hlasitost; před sestříháním přehledně vypíše všechny plánované kroky (každý lze zapnout/vypnout) a uloží novou kopii bez zásahu do originálu.

---

## Technologický základ

- **UI & náhled:** Kotlin, Jetpack Compose, Material 3, AndroidX Media3 `ExoPlayer`
- **Zpracování médií:** `FFmpegKit` (`dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9`) uvnitř `ExportForegroundService`
- **Ukládání:** Všechny hotové soubory se ukládají přímo do složky **`Download`** v telefonu (`MediaStore.Downloads` na Androidu 10+, `FileProvider` + `Environment.DIRECTORY_DOWNLOADS` na Androidu 8–9).
- **Podpora Androidu:** `minSdk 26` (Android 8.0) – `targetSdk 35` (Android 15)
- **Soukromí & offline režim:** Aplikace nic neodesílá na internet a původní soubory v telefonu zůstávají vždy nedotčené.

---

## Sestavení a spuštění

1. Otevři složku `ClipCraft` v **Android Studiu** (JDK 17+ / JBR).
2. Pro podepsaný release build zkopíruj [`keystore.properties.example`](keystore.properties.example) na `keystore.properties` a vyplň vlastní keystore a hesla (soubory `keystore.properties` ani `*.jks` se nikdy necommitují).
3. Spusť unit testy:
   ```bash
   ./gradlew testDebugUnitTest
   ```
4. Sestav release APK:
   ```bash
   ./gradlew lintVitalRelease assembleRelease
   ```

---

## Licence

Tento projekt je licencován pod **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)** — v souladu s použitou knihovnou `ffmpeg-kit-full-gpl`.
