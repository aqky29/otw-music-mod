# Source klien OTW Music

Kode Java untuk Fabric dan NeoForge, aset klien, metadata loader, dan skrip build. Berkas server, kredensial, dan pustaka pemain tidak diperlukan untuk membangun JAR. Sebagian kode kamera dan lirik (Cinematic, Film, WorldLyrics, Panorama, PanoramaType) dipulihkan dari JAR v1.0.2 dengan Vineflower karena PR Panorama hanya berisi distribusi biner.

## Build di Windows

Gunakan Python 3.11+, curl.exe, JDK 25 dan pustaka Minecraft Java 26.4.1. Jalankan dari direktori ini di PowerShell. Sesuaikan kedua direktori dengan instalasi lokal. MC_LIBRARIES harus berisi dependensi game termasuk Gson, Guava, Brigadier, JOML, LWJGL, dan SLF4J. Gunakan pustaka satu versi game untuk menghindari konflik.

```powershell
$env:JAVA_HOME = 'C:\Java\jdk-25'
$env:MC_LIBRARIES = 'C:\Minecraft\libraries'
python build.py
```

Skrip mengunduh dependensi tambahan, memeriksa SHA-256, dan menghasilkan OTWMusic.jar serta OTWMusic-NeoForge.jar di direktori ini. Build tidak menerbitkan rilis. Untuk uji parser dan pencocokan tanpa koneksi setelah build, jalankan perintah berikut.

```powershell
$gson = (Get-ChildItem $env:MC_LIBRARIES -Recurse -Filter 'gson-*.jar' | Select-Object -First 1).FullName
$cp = "OTWMusic.jar;$gson;."
& "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -cp $cp -d . tests/PlaylistTest.java
& "$env:JAVA_HOME\bin\java.exe" -ea -cp $cp otw.music.PlaylistTest
```

Tambahkan URL playlist publik sebagai argumen terakhir untuk menguji pengambilan metadata. Tes lain di tests memerlukan classpath game, loader dan lingkungan uji masing-masing.

Impor hanya membaca metadata publik tanpa login. Parser menggunakan halaman sematan Spotify dan halaman playlist YouTube. Jika format penyedia berubah, periksa PlaylistImport.java dan sesuaikan contoh di tests/PlaylistTest.java.
