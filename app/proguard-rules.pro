-keep class com.alnil.birthdays.** { *; }
-keepclassmembers enum com.alnil.birthdays.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    ** *;
}

# Keep generic signatures, annotations, and TypeToken subclasses for Gson serialization under R8
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,AnnotationDefault
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
