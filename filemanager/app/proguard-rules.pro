# jcifs-ng (SMB) loads some classes by name, and BouncyCastle registers its algorithms (MD4 for NTLM)
# through string class names, so keep both intact.
-keep class jcifs.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.servlet.**
-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
-dontwarn jcifs.**
