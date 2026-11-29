# Android 客户端

佳明体能健康分析 · Jetpack Compose。

数据权威存储为本机 **Room / SQLite**（`filesDir/archive.sqlite3`），schema 与桌面 `data/archive.sqlite3` 对齐。同步走 **RateGate**（15 分钟下限、429 退避、HARD HALT 72h）。冷启动优先 **GDPR ZIP 导入**。

## 环境

- JDK 17+
- Android SDK（`compileSdk` / `targetSdk` 34，`minSdk` 26）
- 在 `android/local.properties` 写明 SDK 路径：

```properties
sdk.dir=/path/to/Android/sdk
```

## 构建 / 测试

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 使用要点

1. **设置 → 导入历史数据**（推荐首次）：选择 Garmin Connect「导出你的数据」的 **ZIP**，或已解压的 **文件夹**。写入本机归档，不打 API。
2. 也可配置 Personal API Key 后点「同步」做增量更新（15 分钟限流）。
3. 数据页首屏：绿/黄/红一句话状态 + 睡眠 / HRV / 近7日负荷 / TSB；长文案在「详情」。
4. 图表使用 **Vico**；详情内含仪表盘面板与晨报/规则警报。
5. HARD HALT 出现后，确认佳明侧冷却结束再在设置里清除。

密钥只保存在 App 私有目录，不会写进仓库。
