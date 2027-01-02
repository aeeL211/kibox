#include "menu/feature_list.hpp"

#include "bbr2/jni_cache.h"
#include "bbr2/jni_util.h"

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
      "Collapse_Buka Kunci",
      "CollapseAdd_100_Toggle_Buka semua driver",
      "CollapseAdd_101_Toggle_Buka semua mobil",
      "CollapseAdd_102_Toggle_Buka semua skin driver",
      "CollapseAdd_103_Toggle_Buka semua skin mobil",

      "Collapse_Ekonomi",
      "CollapseAdd_104_Toggle_Pembelian gratis",
      "CollapseAdd_105_InputValue_2147483647_Set koin",
      "CollapseAdd_106_InputValue_2147483647_Set gems",
      "CollapseAdd_107_InputValue_2147483647_Set decals",
      "CollapseAdd_110_InputValue_2147483647_Set powerup",
      "CollapseAdd_111_Toggle_True_Matikan iklan",
      "CollapseAdd_113_Toggle_Ganti semua chest termewah",

      "Collapse_Progres",
      "CollapseAdd_108_InputValue_2147483647_Set XP",
      "CollapseAdd_109_InputValue_20_Set level",
      "CollapseAdd_112_InputValue_9999_Max level powerup",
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
