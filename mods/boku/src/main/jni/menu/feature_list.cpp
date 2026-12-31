#include "menu/feature_list.hpp"

#include "boku/jni_cache.h"
#include "boku/jni_util.h"

namespace {

jobjectArray copyList(JNIEnv *env, const char *const *text, int count) {
  jclass klassText = klassString(env);
  if (!klassText) return nullptr;

  LocalRef<jobjectArray> result(env,
                                env->NewObjectArray(count, klassText, nullptr));
  if (!result) {
    clearException(env, "NewObjectArray feature list");
    return nullptr;
  }

  for (int i = 0; i < count; i++) {
    LocalRef<jstring> content(env, env->NewStringUTF(text[i]));
    if (!content) {
      clearException(env, "NewStringUTF feature list");
      break;
    }
    env->SetObjectArrayElement(result.get(), i, content.get());
    clearException(env, "SetObjectArrayElement feature list");
  }
  return result.release();
}

}  // namespace

// Every category is one Collapse header and its contents use the CollapseAdd_
// prefix, so every section starts closed when the menu opens. Feature numbers
// are written explicitly in each section body, so moving a row never shifts any
// number and changeFeatureValue() keeps using the same numbers.
jobjectArray featureList(JNIEnv *env) {
  static const char *const features[] = {
      "Collapse_Room",
      "CollapseAdd_6_Toggle_True_Masuk room bersandi",
      "CollapseAdd_37_Button_Ganti kunci pemain",
      "CollapseAdd_29_Toggle_True_Semua perizinan di room",
      "CollapseAdd_9_Toggle_True_Pesan pribadi ikut tampil di chat",
      "CollapseAdd_36_Button_Segarkan data kick",
      "CollapseAdd_PlayerList_Pemain di room ini",

      "Collapse_Dunia",
      "CollapseAdd_5_Toggle_True_Matikan batasan ukuran dunia",
      // 31 owns the visibility of rows 32-34, so it must be added first.
      "CollapseAdd_31_Toggle_Atur dunia sendiri",
      "CollapseAdd_32_Spinner_Latar dunia_Bawaan,Gunung,Hutan,Kota,Gurun,"
      "Hutan mati,Planet",
      "CollapseAdd_33_Spinner_Waktu dunia_Bawaan,Pagi,Senja,Malam",
      "CollapseAdd_34_Spinner_Cuaca dunia_Bawaan,Cerah,Hujan,Badai,Salju,Daun,"
      "Sakura,Cahaya,Bintang,Virus hijau,Virus ungu",

      "Collapse_Akun",
      "CollapseAdd_2_Toggle_True_Nama dan tgl lahir tanpa batas",
      "CollapseAdd_39_Toggle_True_Format teks di semua tempat",
      "CollapseAdd_4_Toggle_True_Tanpa sensor kata kasar",
      "CollapseAdd_7_Toggle_True_Tampilkan detail akun yang disembunyikan",
      "CollapseAdd_27_SeekBar_Jarak geser skin_5_100_25_0",
      "CollapseAdd_0_Toggle_True_Beli item tanpa bayar",
      "CollapseAdd_1_Toggle_True_Slot simpan tanpa batas",

      "Collapse_Senjata dan Efek",
      "CollapseAdd_11_Toggle_True_Tembak terus selama ditahan",
      "CollapseAdd_12_Toggle_True_Buster selalu peluru terkuat",
      "CollapseAdd_13_Toggle_True_Kotoran bisa dilempar berulang",
      "CollapseAdd_14_Toggle_True_Makanan tetap di tangan",
      "CollapseAdd_16_Toggle_True_Tidak terpental saat meledak",
      "CollapseAdd_15_Toggle_True_Getar kamera dimatikan",
      "CollapseAdd_28_Toggle_True_Puing pecahan dimatikan",

      "Collapse_Gerak",
      "CollapseAdd_19_Toggle_Tembus dinding",
      "CollapseAdd_23_SeekBar_Kecepatan pemain_5_50_10_1",
      "CollapseAdd_24_SeekBar_Gravitasi pemain_0_30_10_1",
      "CollapseAdd_38_Toggle_Kamera bebas",
      "CollapseAdd_LivePos_Posisi pemain",
      "CollapseAdd_20_InputValue_1024_Titik X tujuan",
      "CollapseAdd_21_InputValue_1024_Titik Y tujuan",
      "CollapseAdd_22_Button_Pindahkan pemain",
  };
  return copyList(env, features,
                  static_cast<int>(sizeof(features) / sizeof(features[0])));
}

jobjectArray settingList(JNIEnv *env) {
  static const char *const setting[] = {
      "Category_Pengaturan",
      "-1_Toggle_Simpan preferensi",
      "Category_Ikon",
      "-4_SeekBar_Opasitas ikon_10_100_70_0",
      "-5_SeekBar_Ukuran ikon_30_80_45_0",
      "-6_InputText_Sumber gambar ikon",
      "ButtonLink_Lapor bug/saran_https://t.me/aeeL2",
  };
  return copyList(env, setting,
                  static_cast<int>(sizeof(setting) / sizeof(setting[0])));
}
