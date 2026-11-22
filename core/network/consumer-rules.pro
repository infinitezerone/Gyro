# smbj + mbassador (@Handler methods invoked via reflection) + BouncyCastle
-keep class com.hierynomus.** { *; }
-keepclassmembers class * {
    @net.engio.mbassy.listener.Handler <methods>;
}
-keep class net.engio.mbassy.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn org.slf4j.**
