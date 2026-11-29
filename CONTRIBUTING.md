# 贡献指南

这份文档记录本项目的构建、发版流程，以及重构时踩过的坑。改动代码前先扫一眼。

## 一、环境与构建

| 要求 | 版本 |
|---|---|
| JDK | 17 |
| Android SDK | compileSdk 34 / minSdk 24 |
| Gradle | 8.2（仓库自带 wrapper） |

```bash
./gradlew assembleDebug     # 日常构建
./gradlew assembleRelease   # 正式包（需签名配置，见下）
```

**注意**：`.gradle/`、`build/`、`local.properties`、`keystore.properties` 都已加入 `.gitignore`，**不要再提交进仓库**。

## 二、签名

签名材料**不入库**。配置优先级：环境变量 > `keystore.properties`。

本地打正式包时在项目根目录新建 `keystore.properties`：

```properties
storeFile=/绝对路径/release.p12
storePassword=你的密码
keyAlias=release
keyPassword=你的密码
```

CI 上则从仓库 Secret `SIGNING_CONFIG` 读取（base64 的 JSON，含 keystore 与密码），由 `.github/workflows/release.yml` 解出后通过环境变量注入。

> 没有签名配置时，`assembleDebug` 正常可用（走 debug 签名），`assembleRelease` 会产出未签名 APK。

**签名证书一旦更换，已安装用户必须卸载重装**，因为 Android 不允许签名不同的 APK 覆盖安装。

## 三、发版

```bash
git tag v3.29
git push origin v3.29
```

CI 会自动解析版本号（`v3.29` → `versionName=3.29`、`versionCode=32900`）→ 签名 → 构建 → 创建 Release 并附上 APK。

日常提交到 `main` 只触发 debug 构建冒烟，不会发版。

## 四、代码组织

`FloatingWindowService` 已经从 2400+ 行拆成「壳 + 控制器」结构：

```
service/
├── FloatingWindowService.kt      # 生命周期、状态字段、对外 API
├── ClickEngine.kt                # 连点循环、进度、点击反馈
├── RecordingController.kt        # 录制、点位增删、撤回
├── PointPanelController.kt       # 点位列表面板、标记调整
├── TestModuleController.kt       # 测试模块面板、状态栏
├── FloatingWindowController.kt   # 悬浮窗、迷你窗
├── NotificationHelper.kt         # 前台通知
└── AutoClickAccessibilityService.kt
```

**控制器一律写成对 `FloatingWindowService` 的扩展函数：**

```kotlin
internal fun FloatingWindowService.showPointListPanel() {
    // 直接访问服务的 internal 状态，无需传参
}
```

好处是不用把十几个状态字段当参数传来传去；代价是服务成员的可访问性要从 `private` 放宽到 `internal`。

新增功能时，先在对应控制器里加扩展函数，**不要往服务壳里继续堆方法**。

## 五、重构踩坑清单

下面每一条都是真实踩过的，症状 → 原因 → 做法。

### 1. 删方法时留下孤儿注解

**症状**：`error: This annotation is not repeatable`
**原因**：只删了方法体，前面的 `@SuppressLint(...)` 和 KDoc 还留着，注解叠到了下一个方法上。
**做法**：删除方法时**连同其上方的 KDoc 和注解一起删**，直到遇到上一个方法闭合的大括号。

### 2. 扩展函数访问不到 `lateinit` 的后端字段

**症状**：`Backing field of 'var floatingView: View' is not accessible at this point`
**原因**：`::floatingView.isInitialized` 需要访问后端字段，扩展函数没有这个权限。
**做法**：在服务里加一个内部方法：

```kotlin
internal fun isFloatingViewReady(): Boolean = this::floatingView.isInitialized
```

### 3. 扩展函数里不能用 `this@类名`

**症状**：`Unresolved reference: this@FloatingWindowService` 或 `'this' is not defined in this context`
**原因**：`this@类名` 只在类内部的 lambda / 内部类里有效，扩展函数没有这个作用域。
**做法**：函数入口先捕获引用，lambda 里用它：

```kotlin
internal fun FloatingWindowService.runClickingLoop() {
    val self = this
    handler.post { Toast.makeText(self, "...", Toast.LENGTH_SHORT).show() }
}
```

### 4. 嵌套类型必须写全限定名

**症状**：`Unresolved reference: State` / `PointAction` / `PointsDotOverlay`
**原因**：嵌套在服务里的类/枚举/sealed class，在扩展函数里没有隐式作用域。
**做法**：写 `FloatingWindowService.State.IDLE`、`FloatingWindowService.TAG`。

### 5. `companion object` 里的常量是私有的

**症状**：`Cannot access 'TAG': it is private in 'Companion'`
**做法**：需要跨文件用的常量改成 `internal const val`，并加类名限定引用。

### 6. 默认参数里不能引用接收者

**症状**：`Unresolved reference: settings`（出现在参数默认值里）
**原因**：`fun X.f(d: Long = settings.waitDuration)` 的默认值在函数作用域外求值。
**做法**：用哨兵值，函数体内再解析：

```kotlin
internal fun FloatingWindowService.addWaitStep(durationMs: Long = -1L) {
    val waitMs = if (durationMs < 0) settings.waitDuration.toLong() else durationMs
    ...
}
```

### 7. 其他包调用扩展函数要显式 import

**症状**：`Unresolved reference: toggleRecording`（在 `ui/MainActivity.kt`）
**原因**：同包自动可见，跨包不导入就看不到扩展函数。
**做法**：`import com.autoclicker.arknights.service.toggleRecording`。
改动时记得全局搜一遍调用点，`ui/`、`util/` 都可能用到。

### 8. Groovy DSL 的属性赋值歧义

**症状**：`Value is null`
**原因**：`versionCode (expr).toString()` 会被解析成方法调用，链式调用作用在返回值 `null` 上。
**做法**：显式赋值：

```gradle
versionCode = (project.findProperty('versionCode') ?: '19').toString().toInteger()
```

同理 `storeType = (...)`、`signingConfig = ...` 都写成赋值形式。

## 六、R8 / 混淆

`release` 已开启 `minifyEnabled` + `shrinkResources`，规则在 `app/proguard-rules.pro`。

**必须保留的东西**（改数据结构时特别留意）：

- `com.autoclicker.arknights.data.**` —— Gson 靠反射序列化，字段名就是 JSON 的 key
- 清单里声明的 Service —— 系统按类名实例化
- 自定义 View —— 布局或代码里可能反射构造
- `@SerializedName` 标注的字段

APK 体积的大头是 ML Kit 中文 OCR 的内置模型（约 20MB+），混淆压不动。想显著瘦身只能换按需下载版，但国内设备大多没有 Google Play 服务，暂不建议。

## 七、CI

| 工作流 | 触发 | 内容 |
|---|---|---|
| `Build` | push main / PR / 手动 | debug 构建 + `assembleRelease` 校验 R8 + 上传 debug APK |
| `Release` | push `v*` tag / 手动 | 签名、构建、发 Release |

`Build` 里特意加了 `assembleRelease`，就是为了让**混淆规则出错在 PR 阶段暴露**，而不是等到发版。

> `android-actions/setup-android@v3` 现在会失败（它内部调用的 `sdkmanager tools` 包已被 Google 下架），不要再用。运行器自带 SDK，只需按需补齐 `platforms;android-34`。

## 八、提交规范

```
<type>(<scope>): <中文说明>

- 具体改动点
- 为什么这么改
```

`type` 用 `feat` / `fix` / `refactor` / `build` / `ci` / `docs` / `chore`。

重构类提交请**一个职责一个提交**，便于出问题时单独回退。

## 九、改动前自检

- [ ] 没有把 `keystore` / 密码 / `local.properties` 提交进去
- [ ] 跨包调用的扩展函数都加了 import
- [ ] 新增的数据类在 `data` 包下（自动被 R8 保留）
- [ ] 改完在 CI 上看过 `assembleRelease` 是否通过
- [ ] 涉及签名、数据结构、混淆规则的改动，发版后**真机验证**：保存方案 → 重启 → 加载方案
