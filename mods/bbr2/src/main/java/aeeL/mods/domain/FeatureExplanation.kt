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
            "Mengisi koin ke nilai yang diisi. Pakai jumlah wajar, lalu matikan sakelar agar " +
                "saldo tidak ditimpa terus; mati secara bawaan."

        106 ->
            "Mengisi permata ke nilai yang diisi. Pakai jumlah wajar, lalu matikan sakelar " +
                "agar saldo tidak ditimpa terus; mati secara bawaan."

        107 ->
            "Mengisi decal ke nilai yang diisi. Pakai jumlah wajar, lalu matikan sakelar agar " +
                "saldo tidak ditimpa terus; mati secara bawaan."

        108 ->
            "Mengisi XP ke nilai yang diisi. Pakai nilai wajar, lalu matikan sakelar agar " +
                "progres tidak ditimpa terus; mati secara bawaan."

        109 ->
            "Mengisi level ke nilai yang diisi. Pakai nilai wajar, lalu matikan sakelar agar " +
                "level tidak ditimpa terus; mati secara bawaan."

        110 ->
            "Mengisi jumlah item yang dipilih ke nilai yang diisi. Pakai jumlah wajar, lalu " +
                "matikan sakelar agar jumlah tidak ditimpa terus; mati secara bawaan."

        111 ->
            "Menonaktifkan iklan interstitial dan rewarded di perangkat ini. Saat iklan " +
                "dimatikan, hadiah iklan dianggap tidak tersedia; aktif secara bawaan."

        -1 -> "Simpan nilai fitur ke preferensi."

        -4 -> "Transparansi ikon melayang, 10% sampai 100%."

        -5 -> "Ukuran ikon melayang, 30 sampai 80 dp."

        -6 ->
            "Sumber ikon: URL HTTPS, data URI, atau berkas gambar. Kosongkan untuk ikon " +
                "bawaan."

        else -> "Penjelasan fitur ini belum tersedia."
    }
}
