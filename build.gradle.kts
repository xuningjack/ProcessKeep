// 顶层构建脚本：只声明插件版本，具体配置见 app/build.gradle.kts。
// AGP 9.x 内置 Kotlin 支持（Built-in Kotlin），无需、也不能再额外应用 org.jetbrains.kotlin.android。
plugins {
    id("com.android.application") version "9.0.1" apply false
}
