package aeeL.mods.domain

import java.util.Locale

/**
 * Dialog text shown when a feature row is long-pressed. Every explanation is
 * one or two short sentences: what the feature does and the limit worth knowing.
 * featureList computes the number of some rows itself (player list, player
 * position, link), so those rows are recognized by name before the number.
 */
object FeatureExplanation {

    @JvmStatic
    fun textFor(featureNumber: Int, featureName: String?): String {
        val normalizedName = featureName?.lowercase(Locale.ROOT).orEmpty()

        if (normalizedName.contains("pemain di room")) {
            return "Daftar host, pemain sendiri, dan tamu di room."
        }
        if (normalizedName.contains("ikuti pemain")) {
            return "Kamera bebas mengikuti pemain yang dipilih. Tubuh tetap di tempat. Mode " +
                "berhenti saat pemain pindah zona, keluar room, atau tombol ditekan lagi."
        }
        if (normalizedName.contains("aura ledakan")) {
            return "Ledakan muncul terus-menerus di posisi pemain yang dipilih, mengikuti setiap " +
                "update game. Ketuk sekali untuk aura ringan yang tidak menghancurkan tile, " +
                "ketuk dua kali cepat untuk aura merusak yang menghapus tile dan objek setelah " +
                "dikonfirmasi. Ketuk lagi untuk berhenti. Aura berhenti saat target pindah zona " +
                "atau keluar room."
        }
        if (normalizedName.contains("posisi pemain")) {
            return "Posisi X/Y pemain, diperbarui sekali per detik. Angkanya bisa dipakai untuk " +
                "teleport."
        }
        if (normalizedName.contains("muat ulang pemain")) {
            return "Bangun ulang daftar pemain dari data room saat ini. Daftar sudah diperbarui " +
                "otomatis tiap detik, jadi tombol ini tidak memuat ulang room."
        }
        if (normalizedName.contains("kunjungi pemain")) {
            return "Pindahkan tubuh ke tile pemain yang dipilih, atau hanya kamera saat Kamera " +
                "bebas menyala. Pemain di zona lain dimuat lewat transisi zona bawaan game."
        }
        if (normalizedName.contains("tutup room")) {
            return "Ambil alih host bila perlu, tendang semua pemain lain, lalu tutup room " +
                "setelah kamu sendirian. Server Photon bisa menolak permintaan ganti host."
        }
        if (normalizedName.contains("paksa muat menu")) {
            return "Muat daftar fitur tanpa menunggu library game selesai dimuat."
        }
        if (normalizedName.contains("lapor")) {
            return "Buka Telegram @aeeL2 untuk lapor bug atau saran."
        }

        return when (featureNumber) {
            0 ->
                "Item bisa dibeli gratis tanpa Play Billing. Semua tile, model, dan melody " +
                    "langsung terbuka."

            1 -> "Slot simpan model dan melody terbuka tanpa batas."

            2 -> "Nama profil dan tanggal lahir tidak lagi dipotong batas bawaan game."

            4 ->
                "Sensor kata kasar dimatikan di perangkat ini. Pemain lain tetap memakai " +
                    "filternya."

            5 ->
                "Batas ukuran dunia dimatikan. Dunia baru bisa dibuat sampai 600x300 dan room " +
                    "besar tetap bisa dimasuki."

            6 -> "Masuk room bersandi tanpa mengisi sandi."

            7 -> "Detail akun yang disembunyikan pemiliknya tetap terlihat."

            9 -> "Pesan pribadi ikut tampil di chat room sebagai [PM -> nama] dan dicatat di log."

            11 -> "Pistol dan buster menembak terus selama tombol interaksi ditahan."

            12 -> "Buster selalu memakai peluru terkuat."

            13 -> "Kotoran tetap di tangan, jadi bisa dilempar berulang."

            14 -> "Makanan tetap di tangan setelah dimakan."

            15 -> "Getar kamera dimatikan saat ledakan atau tembakan."

            16 -> "Ledakan tidak membuat pemain terpental."

            19 ->
                "Bisa menembus dinding. Tahan tombol turun lalu tombol lompat untuk turun satu " +
                    "blok."

            20 -> "Titik X tujuan teleport. 0 adalah tepi kiri dunia."

            21 -> "Titik Y tujuan teleport. 0 adalah tengah dunia."

            22 -> "Pindahkan pemain ke titik X/Y. Isi X dan Y dulu, lalu ketuk tombol ini."

            23 -> "Kecepatan gerak pemain 0,5x sampai 5,0x. Ketuk angka untuk kembali ke 1,0x."

            24 ->
                "Gravitasi pemain 0,0x sampai 3,0x. Nilai 0,0x membuat pemain melayang. Ketuk " +
                    "angka untuk kembali ke 1,0x."

            27 -> "Batas geser skin dan potret 5 sampai 100. Nilai 25 berarti -25..+25."

            28 -> "Puing tile tidak muncul saat tile pecah."

            29 ->
                "Memakai izin host selama satu aksi: bangun, hancur, area terlindungi, pintu, " +
                    "serta latar, waktu, dan cuaca. Semua izin boneka (interaksi, gerak, dan " +
                    "pengaturan) juga dibuka, begitu juga interaksi dengan pemain lain " +
                    "(pertemanan, cinta, dan kekerasan), selama fitur ini menyala. Menu dan " +
                    "keluar room tetap memakai izin asli. Kamu tetap harus sudah diterima host."

            30 ->
                "Skin tamu tersimpan otomatis ke slot model kosong. Room ramai bisa membuat game " +
                    "lebih berat."

            31 ->
                "Atur latar, waktu, dan cuaca dunia hanya di perangkat ini. Tidak dikirim ke " +
                    "pemain lain."

            32 ->
                "Latar dunia pilihan sendiri. Bawaan mengikuti host. Aktif hanya saat Atur dunia " +
                    "sendiri menyala."

            33 -> "Waktu dunia pilihan sendiri. Bawaan mengikuti host."

            34 -> "Cuaca pilihan sendiri. Bawaan mengikuti host."

            35 ->
                "Potret tamu tersimpan otomatis ke slot potret kosong. Room ramai bisa membuat " +
                    "game lebih berat."

            36 ->
                "Hentikan tendangan ulang tamu yang pernah di-kick. Sebagai host, daftar ban " +
                    "bawaan ikut dikosongkan."

            37 ->
                "Buat kunci pemain baru supaya bisa masuk lagi ke room yang mem-ban kunci lama. " +
                    "Berlaku sampai game ditutup."

            38 ->
                "Kamera bergerak sendiri, tubuh tetap di tempat. Ketuk dua kali arah gerak untuk " +
                    "mempercepat kamera."

            39 ->
                "Tag [] dari chat berlaku di nama, chat, profil, dan teks lain. Tag ukuran ([y], " +
                    "[y=...], [/y]) dan transparansi [XX] dihapus."

            -1 -> "Simpan nilai fitur ke preferensi. Kamera bebas tidak ikut disimpan."

            -4 -> "Transparansi ikon melayang, 10% sampai 100%."

            -5 -> "Ukuran ikon melayang, 30 sampai 80 dp."

            -6 ->
                "Sumber ikon: URL HTTPS, data URI, atau berkas gambar. Kosongkan untuk ikon " +
                    "bawaan."

            else -> "Penjelasan fitur ini belum tersedia."
        }
    }
}
