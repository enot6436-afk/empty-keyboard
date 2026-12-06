# Правила R8 для release-сборки.
#
# Здесь только то, что R8 не может решить сам: отладочные логи, которые
# нужно вырезать, и библиотеки, к которым обращаются по имени файла.

# --- Отладочные логи --------------------------------------------------------
# В release вызовы Log.v, Log.d и Log.i вырезаются целиком: вместе с вызовом
# пропадает и сборка строки, которую он печатал. Это P1-требование:
# диагностические события не должны оставаться в release-логах.
# Предупреждения и ошибки (Log.w, Log.e) остаются: по ним видно сбой,
# но без пользовательского текста и без message исключения.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# --- Распаковка сжатых словарей и моделей ---------------------------------
# Декодер brotli открывается из кода распаковки ассетов, который R8 видит,
# но оставлять его целиком надёжнее: библиотека маленькая (98 КБ), а сбой
# распаковки означает, что не работают подсказки.
-keep class org.brotli.dec.** { *; }
-dontwarn org.brotli.dec.**

# --- TensorFlow Lite --------------------------------------------------------
# Интерпретатор держит native-методы: их имена переименовывать нельзя,
# иначе UnsatisfiedLinkError при загрузке модели.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# --- Имена классов ----------------------------------------------------------
# Сервис и экраны видны в crash-логах и в журнале системы: имена оставляем
# читаемыми, даже если тело класса R8 перепишет.
-keepnames class com.example.emptykeyboard.EmptyKeyboardService
-keepnames class com.example.emptykeyboard.MainActivity
-keepnames class com.example.emptykeyboard.ThemesActivity
-keepnames class com.example.emptykeyboard.WallpaperGeneratorActivity
