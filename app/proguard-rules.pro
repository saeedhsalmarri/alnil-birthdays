-keep class com.alnil.birthdays.** { *; }

# Keep generic signatures and TypeToken subclasses for Gson serialization under R8
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
