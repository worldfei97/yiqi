# 本地依赖

## gdx-gltf-2.3.0.jar

- 用途：VRM（glTF/GLB）加载与 PBR 材质渲染（3D 桌宠）。
- 来源：https://github.com/mgsx-dev/gdx-gltf
- 版本：2.3.0（JitPack `com.github.mgsx-dev.gdx-gltf:gltf:2.3.0`）
- 许可：Apache License 2.0
- 为什么放这里：该库只发布在 JitPack，构建时会依赖外网；收进仓库后 `--offline` 也能构建。
- 升级方式：替换同名 jar，并同步更新 `build.gradle.kts` 里的文件名。
