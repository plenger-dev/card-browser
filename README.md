# Card Browser 2

Browser Android multi-profil untuk pemakaian pribadi. Versi 2 memakai
nama paket `app.cardbrowser2`, jadi bisa terpasang berdampingan dengan
Card Browser lama tanpa menghapus sesi di aplikasi lama. Build GitHub
adalah versi release bertanda tangan kunci tetap dari rahasia repo
(`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`,
`RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`), jadi update release
berikutnya bisa dipasang menimpa.

- Awalnya 3 card, tiap card punya sesi login terpisah. Layar awal hanya
  menampilkan card terpakai; card kosong disembunyikan tanpa dihapus dan
  bisa dimunculkan lagi lewat tekan lama ikon tambah card di atas.
- Card bisa dihapus: tekan lama card di layar awal, atau tombol
  "Hapus card" di dialog edit nama card. Menghapus card menghapus tab
  dan sesi login card itu saja.
- Di dalam card bisa tambah tab; tab-tab satu card memakai sesi yang sama.
- Tambah card berarti sesi baru yang beda.
- Bisa membuka situs apa pun, bukan hanya satu layanan.
- Header browser dua baris: nama card, ikon tab, ikon home dan reload
  vektor; lalu tombol back `<`, kolom alamat (ketuk untuk mengubah),
  tombol forward `>`, dan tombol cookie kecil di header. Cookie tidak
  lagi melayang menghalangi halaman.
- Ikon tab digambar vektor di dalam aplikasi. Tab Muse memakai avatar
  profil akun card itu bila terdeteksi dari halaman Muse, atau avatar
  pilihan pemilik: tekan lama ikon Muse lalu "Pilih avatar akun dari
  foto". Avatar manual tidak ditimpa deteksi otomatis.
- Panel cookie membuka daftar cookie tab itu: lihat dan salin cookie
  header saja.
- Di halaman Muse, Enter di kolom ketikan membuat garis baru, bukan
  langsung mengirim; kirim lewat tombol kirim di halaman. Tombol `+`
  lampiran memberi pilihan "Foto atau video" lewat pemilih galeri
  Android atau "File" lewat pemilih dokumen.
- Ikon aplikasi dan tema hijau zamrud-mint-emas mengikuti gambar pilihan pemilik.
- Perisai biru kecil selalu melayang (redup bila tidak ada kartu, berangka
  merah bila ada kartu izin menunggu) di layar awal dan di semua card.
  Semua tab muse.ai di semua card/akun dipindai, jadi kartu izin dari
  akun lain tetap kelihatan dan bisa disetujui walau pemilik sedang
  membuka akun lain; tab Muse di card lain dimuat di latar belakang
  supaya kartunya terdeteksi. Tekan perisai untuk melihat ringkasan lalu
  memilih setujui sekali, selalu izinkan (bila ditawarkan kartu), atau
  tolak, atau membuka akun pemilik kartu itu. Panel perisai bisa dibuka
  kapan pun untuk menyalakan auto-approval (30 menit, 2 jam, atau terus
  sampai dimatikan) sebelum kartu datang; menyalakan waktunya sekaligus
  mencentang "setujui sekali" bila belum ada jenis terpilih, dan
  mencentang jenisnya sekaligus menyalakan waktunya 2 jam bila mati.
  Jenisnya tetap pilihan pemilik: setujui sekali, selalu izinkan,
  dan/atau kartu pembayaran. Setiap persetujuan otomatis dicatat di log
  panel (maksimal 100 catatan).
- Tanpa grup, proxy, spoof, atau fingerprint.

Cookie header adalah kunci login. Jangan membagikannya ke siapa pun.

## Unduh APK

APK hasil build diterbitkan sebagai berkas rilis `card-browser.apk`
pada rilis `v0.1.0` di repo ini.
