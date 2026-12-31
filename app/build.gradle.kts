plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.vyvyairi"
    compileSdk = 35 // Giữ nguyên mức compileSdk hiện có trong repo của bạn

    defaultConfig {
        applicationId = "com.example.vyvyairi"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        // Chỉ giữ arm64-v8a để build nhanh và khớp máy Android 12 GB RAM
        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        // Truyền cờ C++17 cho cầu nối JNI vyvy_llama.cpp
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
            }
        }
    }

    // Trỏ tới CMakeLists.txt đã tạo ở app/src/main/cpp/
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.webkit:webkit:1.12.1")
}
