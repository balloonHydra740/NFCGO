# NFCGO R8 规则

# ZXing 通过反射查找解码器，保留其实现避免被裁剪。
-keep class com.google.zxing.** { *; }
-keep interface com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# NFC / 系统 API 由平台提供，不需要额外规则。
# Compose 与 AndroidX 自带 consumer 规则，无需手写。

# 保留行号，便于线上崩溃定位。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
