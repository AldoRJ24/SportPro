# R8 solo quita lo que no se usa de las bibliotecas.
# Sin cambiar nombres: los errores que reporte alguien se pueden leer.
-dontobfuscate
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable

# Código propio: completo (rutas, modelos y pantallas)
-keep class com.sportpro.app.** { *; }

# Supabase y Ktor leen sus modelos con serialización y cargan el motor de red por nombre
-keep class io.github.jan.supabase.** { *; }
-keep class io.ktor.client.engine.** { *; }
-keep class io.ktor.serialization.** { *; }
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * { kotlinx.serialization.KSerializer serializer(...); }

# Clases opcionales que no existen en Android
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
