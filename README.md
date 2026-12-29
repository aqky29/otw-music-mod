# OTW Music v1.0.4 · Playlist Spotify dan AFK saat duduk

Mod client untuk Minecraft Java 26.3 dan 26.4 dengan Java 25. Unduh **satu** JAR sesuai loader profil Minecraft yang kamu pakai.

| Loader | Unduh | Kebutuhan |
| --- | --- | --- |
| Fabric | [OTWMusic.jar](https://github.com/aqky29/otw-music-mod/releases/download/latest/OTWMusic.jar) | Fabric Loader 0.20.0 atau lebih baru dan Fabric API sesuai versi game |
| NeoForge | [OTWMusic-NeoForge.jar](https://github.com/aqky29/otw-music-mod/releases/download/latest/OTWMusic-NeoForge.jar) | NeoForge 26.3.0.119 atau NeoForge 26.4.x sesuai versi game |

Tutup game, ganti JAR OTW Music lama di folder `mods` profil yang dipakai, lalu buka Minecraft. Jangan pasang kedua JAR pada satu profil. Versi NeoForge berjalan tanpa Fabric API. Pengaturan dan playlist tersimpan di folder `config` masing-masing profil.

## Impor playlist Spotify dan YouTube Music

Di `/music`, klik **+** di samping **Playlist kamu**. Tempel tautan publik dari `open.spotify.com/playlist/…` atau `music.youtube.com/playlist?list=…`, lalu tekan **Impor**. Daftar baru disimpan di perangkat dan dibuka otomatis jika formulir masih aktif. Nama yang sama mendapat akhiran angka.

- Mod membaca hingga 100 lagu dari halaman pertama yang tersedia. Playlist privat, tautan pendek Spotify, dan daftar personal yang memerlukan login belum didukung.
- Playlist Spotify langsung muncul setelah daftar lagu terbaca. Kamu bisa menutup panel sambil bermain. Mod mencari padanan judul dan artis di katalog OTW dengan tiga pencarian latar belakang dan satu jalur prioritas untuk lagu yang kamu pilih. Versi lagu bisa berbeda. Hasil yang cocok disimpan di perangkat untuk impor berikutnya. Klik lagu bertanda **Ulang** untuk mencoba lagi. Pencocokan yang tertunda dilanjutkan saat terhubung kembali. YouTube Music memakai ID video langsung.
- Angka hasil impor menghitung lagu yang terbaca dari halaman publik. Jumlahnya bisa lebih kecil daripada isi playlist asli. Impor tidak menyinkronkan perubahan berikutnya.

[Kode sumber klien dan panduan build](src/)

## AFK Cinematic · Panorama

AFK Cinematic kini bisa aktif saat duduk diam, termasuk pada kursi yang menggunakan entitas tunggangan. Naik, turun, bergerak, atau menoleh akan mengulang waktu tunggu. Pastikan musik sedang diputar, panel tertutup, dan **Lirik layar penuh saat diam** aktif.

Buka `/music` → **Tampilan → Lainnya → AFK Cinematic**. Aktifkan **Lirik layar penuh saat diam** dan **Kamera otomatis**, lalu pilih **Panorama** di **Gaya kamera**. Klik **Preview 30 dtk** untuk mencoba. Jika belum ada lagu dengan lirik tersinkron, pratinjau memakai lirik contoh.

- **Kamera jauh** — Kamera menjauh dari pemain dan menyusuri lanskap hingga 112 blok, tergantung jarak render dan chunk yang sudah tampil. Jika tidak ada jalur aman, kamera tetap di posisi biasa.
- **Gerakan kamera** — Panorama memilih dari delapan gerakan dan menghindari tiga gerakan terakhir. Atur **Kecepatan kamera** dan **Durasi tiap sudut**, atau aktifkan **Ikuti dinamika musik** untuk menyesuaikan perpindahan sudut dengan lagu.
- **Lirik 3D** — Lirik tersinkron tampil besar di dunia dengan font, warna, dan cahaya dari pengaturan lirik 3D. Saat terhalang blok, lirik mencari ruang lebih tinggi atau lebih dekat ke kamera. Jika ruangnya masih tertutup, lirik menunggu sampai ada tempat yang aman tanpa beralih ke teks 2D.

## Jadikan Zona

Saat memutar lagu pribadi, buka `/music` dan klik **Jadikan Zona** di sebelah tombol lagu berikutnya. Di jendela kecil tombolnya berada di atas kontrol volume. Beri nama zona, atur ukuran dan volume dasar, lalu pilih **Buat Zona**. Pusat zona mengikuti posisimu saat konfirmasi.

- **Lanjut dari** memakai posisi ketika kamu mengonfirmasi. Jika lagu sedang di 2:35, pendengar mengikuti posisi itu. Matikan untuk mengulang dari awal.
- **Bagikan lirik dan offset** menyalin sumber atau versi lirik yang dipilih dan koreksi waktu lagu pertama. Lirik tempelan hanya dibagikan jika kamu mengaktifkan opsi ini secara sengaja. Teksnya bisa dibaca lewat server.
- **Sertakan antrean** menyertakan urutan yang tersedia ketika dialog dibuka, mulai dari lagu sekarang. Opsi ini awalnya mati. Setelah lagu terakhir, antrean diulang. Jika hanya satu lagu dipilih, lagu itu diulang.

Quick Zone memerlukan backend musik yang mendukung `/zones/quick`. Pemutar pribadi tetap berjalan jika penyimpanan gagal. Zona mendukung hingga 200 lagu streaming dengan ID video dan durasi yang diketahui. Siaran live, file lokal, dan entri add-on tanpa ID video dilewati. Jumlah lagu yang dilewati terlihat di dialog.

Gunakan nama baru atau pilih zona milikmu. Mengganti zona yang sudah ada memerlukan konfirmasi. Volume pribadi, mute, dan pengaturan audio Minecraft setiap pendengar tetap berlaku.

## Fitur v1.0.0

- **Kontrol zona** — Host bisa membagikan pilihan lirik dan offset per lagu, serta mengatur volume dasar zona. Pendengar tetap bisa memilih lirik pribadi, mengatur volume sendiri, atau mematikan suara.
- **Adaptive Cinematic** — Kamera saat AFK menyesuaikan jarak dengan ruang sekitar dan mengikuti waktu lirik serta ketukan yang terdeteksi. Coba lewat **Tampilan → Lainnya → Preview 30 dtk**.
- **Audio pribadi** — Mode otomatis dapat beralih ke FLAC bila tersedia dari server. Cek format yang sedang diputar di **Pengaturan**.

## Perintah zona

Sebagai alternatif, ketik `/music zone set base 30` untuk membuat zona 30 × 30 blok di posisimu. Lagu dimulai dari awal. Gunakan `/music zone join` untuk mendengarkan dan `/music zone here` untuk memeriksa zona.

Kontrol host memerlukan backend yang mendukung fitur ini dan client minimal v1.0.0 pada setiap pemain yang ingin ikut. Untuk zona lama tanpa host, gunakan `/music zone play <judul atau tautan>` dari dalam zona untuk mengganti lagu sekaligus mendaftarkan host. Simpan file `.zone-key` milik profilmu saat pindah perangkat. Jangan membagikan kunci tersebut.

| Perintah | Fungsi |
| --- | --- |
| `/music zone volume 80` | Host mengatur volume dasar zona ke 80% |
| `/music zone offset -200` | Host memundurkan tampilan lirik lagu ini 200 ms |
| `/music zone lyrics personal` | Menggunakan lirik pribadi |
| `/music zone lyrics zone` | Mengikuti lirik zona atau membagikan perubahan sebagai host |
| `/music update` | Memeriksa pembaruan mod |

Di tab **Lirik**, perhatikan tulisan **Host · Perubahan dibagikan**. Setelah dikonfirmasi, lirik yang ditempel ke zona dapat dibaca melalui server. Pilih **Pakai pribadi** bila perubahan hanya untukmu.

## Antrean dan lirik

Gunakan tab **Lirik** untuk memilih sumber dan menyesuaikan waktu per lagu. Buka `/music` dan klik **Antrean** di pemutar bawah atau kartu **Zona** untuk melihat daftar putar bersama, dimulai dari lagu yang sedang diputar. Gulir atau gunakan panah untuk melihat semua lagu. Tombol **+** menyimpan lagu ke playlist pribadi tanpa mengubah siaran. Gunakan `/music queue` untuk melihat urutan di chat.

## Pemutar

Buka panel dengan `/music` atau `/music panel`. Beranda menampilkan kartu Pilihan untukmu, riwayat putar, dan pilihan suasana. Gunakan roda mouse untuk menggulir, klik panah untuk melihat kartu berikutnya. Saat tidak mengikuti zona, kartu Zona menampilkan lagu area yang bisa diputar pribadi. Untuk mengikuti siaran area gunakan Pengaturan atau `/music zone join`. Ketik judul atau artis di Cari untuk melihat hasil langsung. Klik lagu untuk mendengarkan atau tekan Enter untuk hasil pertama.

Saat panel terbuka, F1 sampai F6 memilih Beranda, Cari, Playlist, Lirik, Tampilan, dan Pengaturan. Sampul utama menggunakan versi resolusi tinggi jika tersedia.

Autoplay pribadi menyiapkan lagu berikutnya setelah kamu memilih hasil pencarian. Jika rekomendasi kosong, mod mencoba hasil pencarian lain. Atur dari Pengaturan → Autoplay atau `/music radio on` dan `/music radio off`. Preferensi lama dipertahankan. Playlist mengikuti urutannya sendiri. Autoplay pribadi tidak mengubah siaran party atau zona.

Buka Playlist, pilih Baru, masukkan nama dan tekan Buat. Pilih playlist tujuan dengan mengeklik namanya, lalu klik + di samping lagu. Klik tanda centang untuk menghapus lagu dari playlist terpilih. Riwayat dan playlist disimpan per akun di perangkat ini. Tab Lirik dan Pengaturan tetap bisa dibuka saat lagu diputar.

Zona streaming satu lagu dengan durasi yang diketahui mendapat antrean bersama berisi lagu awal dan hingga 12 rekomendasi dari backend OTW Music terbaru jika tersedia. Antrean diulang setelah lagu terakhir. Semua pemain perlu versi 0.9.0 atau lebih baru agar saat masuk mereka mengikuti lagu dan posisi yang sama. Playlist folder lokal dan siaran live tidak memakai jadwal ini. Tombol sebelumnya dan berikutnya tidak mengubah jadwal zona. Autoplay pribadi tetap terpisah.

Kontrol mencakup putar, jeda, sebelumnya, berikutnya, stop, volume, bisu, HUD, Radio pribadi, party, dan zona. Saat dalam party, tombol sebelumnya dan berikutnya mengubah lagu untuk semua pendengar. Stop menonaktifkan party dan zona untukmu.

Jika lirik terlambat, gunakan +50 untuk memajukannya 50 ms. Gunakan −50 jika terlalu cepat. Reset mengembalikan offset ke nol. Offset dan pengaturan HUD disimpan per akun. Untuk video, klien meminta gambar sampul ke i.ytimg.com. Equalizer tampil saat gambar tidak tersedia.

Panel lirik memakai animasi sapuan warna. Mod menggunakan timestamp dari sumber lirik bila tersedia dan memperkirakan waktu suku kata untuk baris yang hanya punya satu timestamp.

## Kontrol pribadi

| Perintah | Efek untuk pemain yang mengetik |
| --- | --- |
| `/music stop` | Menghentikan pemutaran dan menonaktifkan party serta zona sampai bergabung kembali |
| `/music party leave` atau `/music party join` | Keluar dari siaran global atau ikut kembali |
| `/music zone leave` atau `/music zone join` | Menonaktifkan atau mengaktifkan musik zona |
| `/music play <judul>` | Memutar musik pribadi tanpa diambil alih siaran global |
| `/music radio on` atau `/music radio off` | Mengatur rekomendasi pribadi |

Pilihan mendengarkan party, zona, dan Radio disimpan per akun di perangkat ini. Alias `area` berlaku untuk `zone`. Gunakan `leave` untuk keluar sendiri. Host dapat menggunakan `/music zone stop` untuk menghapus zona bagi semua pemain.

## Kontrol bersama

`/music party radio on` dan `/music party radio off` mengatur rekomendasi seluruh siaran pada backend terbaru. Radio awalnya nonaktif. Menonaktifkan Radio menghapus rekomendasi berikutnya dan mempertahankan lagu yang sedang diputar. `/music all stop` menghentikan siaran untuk semua pemain.
