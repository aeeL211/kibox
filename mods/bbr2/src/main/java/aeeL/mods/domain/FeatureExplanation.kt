package aeeL.mods.domain

/**
 * Dialog text shown when a feature row is long-pressed. Every explanation is
 * one or two short sentences: what the feature does and the safe limit worth
 * knowing. Feature numbers match the native list and [FeatureIds].
 */
object FeatureExplanation {

    @JvmStatic
    fun textFor(featureNumber: Int, featureName: String?): String = when (featureNumber) {
        100 ->
            "Membuka semua pengemudi untuk dipilih di menu game. Hanya berlaku di perangkat " +
                "ini dan mati secara bawaan."

        101 ->
            "Membuka semua mobil untuk dipilih di menu game. Hanya berlaku di perangkat ini " +
                "dan mati secara bawaan."

        102 ->
            "Membuka semua skin pengemudi. Hanya berlaku di perangkat ini dan mati secara " +
                "bawaan."

        103 ->
            "Membuka semua skin mobil. Hanya berlaku di perangkat ini dan mati secara bawaan."

        104 ->
            "Pembelian dalam aplikasi dianggap gratis di perangkat ini. Tidak mengubah " +
                "riwayat pembelian di server dan mati secara bawaan."

        105 ->
            "Mengisi koin ke nilai yang diisi; koin yang didapat sesudahnya ikut ditambahkan. " +
                "Mati secara bawaan."

        106 ->
            "Mengisi permata ke nilai yang diisi; permata yang didapat sesudahnya ikut " +
                "ditambahkan. Mati secara bawaan."

        107 ->
            "Mengisi semua decal tersembunyi ke jumlah yang diisi dan menambah saldo decal. " +
                "Pakai jumlah wajar, lalu matikan sakelar agar jumlah tidak ditimpa terus; mati " +
                "secara bawaan."

        108 ->
            "Mengisi total XP dari level 1 ke nilai yang diisi; level dan sisa XP dihitung " +
                "otomatis. Pakai nilai wajar, lalu matikan sakelar agar progres tidak ditimpa " +
                "terus; mati secara bawaan."

        109 ->
            "Mengisi level ke nilai yang diisi. Pakai nilai wajar, lalu matikan sakelar agar " +
                "level tidak ditimpa terus; mati secara bawaan."

        110 ->
            "Mengisi jumlah item upgrade untuk semua power-up ke nilai yang diisi. Pakai " +
                "jumlah wajar, lalu matikan sakelar agar jumlah tidak ditimpa terus; mati " +
                "secara bawaan."

        111 ->
            "Menonaktifkan iklan interstitial dan rewarded di perangkat ini. Saat iklan " +
                "dimatikan, hadiah iklan dianggap tidak tersedia; aktif secara bawaan."

        112 ->
            "Menaikkan level semua power-up ke nilai yang diisi tanpa menurunkan yang sudah " +
                "lebih tinggi. Matikan sakelar agar level tidak ditimpa terus; mati secara " +
                "bawaan."

        113 ->
            "Semua toolbox yang baru dibuka berisi hadiah Star Toolbox level maksimum. Isi " +
                "slot yang sudah diundi sebelum fitur dinyalakan tidak berubah; mati secara " +
                "bawaan."

        -1 -> "Simpan nilai fitur ke preferensi."

        -4 -> "Transparansi ikon melayang, 10% sampai 100%."

        -5 -> "Ukuran ikon melayang, 30 sampai 80 dp."

        -6 ->
            "Sumber ikon: URL HTTPS, data URI, atau berkas gambar. Kosongkan untuk ikon " +
                "bawaan."

        else -> "Penjelasan fitur ini belum tersedia."
    }
}
