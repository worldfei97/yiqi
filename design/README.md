# 意栖 · 应用图标

正式稿：[icon.svg](icon.svg)「落点」。

- **对勾** ＝ 待办；长笔收平成一根**栖木** ＝ 「想法有落脚处」。
- **黄点** ＝ 记事/想法，落在栖上（勾＝待办，点＝安顿下来的想法）。
- 配色：品牌蓝渐变 `#4F83F2 → #3E68DE`（中点≈主色 `#4778E8`），白勾，黄点 `#F2C94C`（清单色板第 7 色）。
- 1024 设计坐标里全部笔迹（含 90px 圆头端帽）控制在中心 r=312（Android 自适应图标 66dp 安全区）内：起笔特意收到 `(240,578)`，圆头端帽最远点 32.5dp < 33dp。

## 生成物

| 目标 | 文件 | 来源 |
|---|---|---|
| Android 前景/单色层 | `androidApp/src/main/res/drawable/ic_launcher_foreground.xml`（矢量，直接手写自 icon.svg 坐标 ×108/1024） | icon.svg |
| Android 底色 | `androidApp/src/main/res/drawable/ic_launcher_background.xml`（垂直渐变） | icon.svg |
| 桌面 MSI/exe | `desktopApp/icons/yiqi.ico`（16/24/32/48/64/256，未压缩 32bpp DIB 条目，字节序 B,G,R,A） | GenIcon.java |
| 桌面托盘 | `desktopApp/src/main/resources/icon/tray-32.png` | GenIcon.java |
| 桌面窗口 | `desktopApp/src/main/resources/icon/icon-64.png` | GenIcon.java |

## 重新生成桌面资源

```bash
JDK="/c/Program Files/Eclipse Adoptium/jdk-17.0.20.101-hotspot"
mkdir -p /tmp/yiqi-gen && "$JDK/bin/javac" -d /tmp/yiqi-gen design/tools/GenIcon.java
"$JDK/bin/java" -cp /tmp/yiqi-gen GenIcon "F:/20_projects/yiqi"
```

GenIcon.java 内嵌同一套几何常量，改图标先改 `design/icon.svg`，再同步改 GenIcon 与 Android 矢量。

## 探索记录

`concept-b-nest.svg`（落巢）、`concept-c-roof-check.svg`（檐下勾）为落选方向；`variant-*.svg` 为方案 A 的鸟形/符号迭代（最终取 A3「落点」，弃鸟形）。`preview.html` / `birds.html` 是对比页；`*.png` 为渲染预览，不入仓。
