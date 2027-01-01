# Ray tracing on the SDL GPU renderer

## How it works

SDL GPU gives no access to its Vulkan device and can only turn on the core features of Vulkan, not ray queries. SDL 3.4.14 does not even enable the extensions it is asked for.
So Angelica hands SDL a small native library in place of the Vulkan loader (`SDL_HINT_VULKAN_LIBRARY`): the shim.

* It forwards every call to the real Vulkan loader.
* On `vkCreateDevice` it adds `VK_KHR_acceleration_structure`, `VK_KHR_ray_query`, `VK_KHR_deferred_host_operations`, their features, and a second queue in SDL's queue family.
* It keeps the device and its queue family so the Java side can build acceleration structures with LWJGL's Vulkan bindings.

If the GPU lacks something, the shim creates the device exactly as SDL asked and ray tracing reports itself unavailable.

Code:

| Where | What |
|---|---|
| `sdl-gpu/src/main/native/vkrt/vkrt_shim.c` | the shim (C, no Vulkan headers needed) |
| `sdl-gpu/.../sdlgpu/rt/VkRtShim.java` | loads the shim, gives it the real loader |
| `glsm/.../glsm/rt/RayTracing.java` | the switch |
| `sdl-gpu/.../sdlgpu/rt/VkRt.java` | entry point, status |
| `sdl-gpu/.../sdlgpu/rt/VkRtSelfTest.java` | one triangle, three rays, run once at start |

## Build

Needs JDK 25 like Angelica, plus a C compiler: `cc` on Linux x86_64, MinGW-w64 `gcc` on Windows x86_64 (for example from MSYS2, on the `PATH`). Set `CC` to use another one with the same options, like `clang`.
The jar only has the shim of the system it was built on. For one jar that works on both, build with

```
./gradlew assemble -PvkrtAllPlatforms=true
```

This needs no C compiler: Gradle downloads [Zig](https://ziglang.org/) (up to 100 MB, once) and builds both shims with it, on Linux or Windows x86_64. If that fails, the build fails.
CI and releases always build this way (`CI` is set); `-PvkrtAllPlatforms=false` turns it off. The Zig version and checksums are in `buildSrc/src/main/kotlin/VkrtShims.kt`.
Otherwise:

```
./gradlew assemble
```

The jar to install is `build/libs/angelica-<version>.jar`, the one without a suffix. `./gradlew :test :sdl-gpu:test` runs the unit tests; `./gradlew build` also runs the OpenGL tests, which need a display and `xrandr`.

The Gradle task `:sdl-gpu:buildVkrtShim` (`buildVkrtShims` for all platforms) compiles the shim into the jar.
Without a C compiler the normal build still works, but ray tracing says "this jar was built without the Vulkan shim".

## Turn it on

Video settings > Renderer: SDL GPU (Vulkan driver), `-Dangelica.vkrt=true` in the JVM arguments, then restart.
The log has one line from the self-test: `self-test PASS` means ray queries work on this GPU.

It needs the `angelica-lwjgl-vulkan` jar in the mods folder, same as the Vulkan renderer. Without it the log says so and ray tracing stays off.

## Contributing

* Keep RT code behind the switch: with ray tracing off, nothing may change.
