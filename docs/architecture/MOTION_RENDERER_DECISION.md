# TV-501 Motion renderer decision

> **Owner decision:** TV-501 feasibility/direction approved for local desktop, not production licence clearance. [Local motion export contract](MOTION_LOCAL_EXPORT.md) supersedes server worker proposal; TV-540 tests actual 4K/60, TV-547 gates distribution. Android/iOS initially play vectors; later personal Wrapped sharing is independent (TV-550–554). Results below are historical 1080p/30 evidence.

**Decision:** Historical feasibility passed. Owner approves isolated Debian FFmpeg/libx264 as compatible local desktop candidate. TV-540 qualifies 4K/60, TV-542 runnable host, TV-547 actual distribution/licence clearance. TV-514/515 prepare local export; Android/iOS initially play vectors; later personal Wrapped sharing is independent (TV-550–554).

## Rendering and packaging

The spike runs in the existing `:composeApp:jvmTest --tests '*MotionRenderer*'` Gradle worker. It registers the Compose Skiko graphics and text backends before creating paths or measuring text and loads the three Inter weights bundled in `composeResources/font` through `Res.readBytes`. The synthetic fixture reuses the Wrapped layout and Canvas drawing and the existing Robinson atlas projection. A Compose `Canvas` rendered through `ImageComposeScene` models preview. A separate Skia raster surface receives the same drawing with a frame index and a fixed density. The test compares the pixels of all 90 preview and sequential raster frames and hashes repeated out-of-order raster requests. This establishes parity on one JVM and Skia build, with browser and mobile parity left for the shared preview work.

For encoding, the test streams one RGBA frame at a time to a child container. Docker runs the encoder as UID 65532 with a read-only root, no bind mounts, no network, all capabilities dropped, and a 48 MiB scratch tmpfs. The container is limited to 2 CPUs, 448 MiB of memory with swap disabled, and 64 processes. A 90-second command timeout caps each invocation inside the container, with a 110-second timeout around the Docker client. The encoder writes a fast-start H.264 MP4 to scratch and sends it back through stdout. Test artifacts are temporary. The benchmark uses 30 fps, `libx264` veryfast/CRF 20, `yuv420p`, limited-range BT.709 matrix/primaries and an explicitly signaled sRGB transfer. `ffprobe` counts decoded frames and verifies the format, color tags, dimensions, cadence and duration. Decoded first-frame RGB swatches must match the source within 8 levels per channel.

TV-514 should package the pinned Compose/Skiko JVM rasterizer and read-only versioned assets with a supervised encoder. The Gradle entry point above is the working spike. A production entry point belongs in TV-514 once approved. Test the final image and fonts, supported playback targets, production scene mixtures, cancellation and timeout cleanup, and concurrent-job budgets before release.

## Codec and deployment options

| Option | Assessment |
| --- | --- |
| Isolated Debian FFmpeg with `libx264` | Recommended candidate. Debian's build is GPL-2.0-or-later with `--enable-gpl` and without `--enable-nonfree`. Keep the encoder as a separately invoked process. Review obligations for the image, notices, corresponding source and any redistribution, along with H.264 patent licensing for the target jurisdictions and use. Those obligations require review even with process isolation. |
| LGPL FFmpeg with an alternative H.264 encoder | Requires a separately pinned and qualified build. For an OpenH264 candidate, review the codec license, binary distribution terms and any applicable patent coverage, then repeat parity, quality, size and timing checks. |
| Managed transcoding | Requires an approved provider, cost review and privacy terms for private videos. The JVM still renders frames, and uploading them adds bandwidth and changes the operating model. |

## Reproduction

Run on Linux x86-64 with Java 21, the existing Gradle wrapper, and Docker. Run `scripts/check.sh composeApp '*MotionRenderer*'` for the preview and random-access assertions. The opt-in run below adds video validation and the benchmark. The package pins record the tested build. Publish and pin a reviewed image digest for deployment and retain the resolved package source versions.

```bash
mkdir -p /tmp/tripventory-motion-encoder
cat > /tmp/tripventory-motion-encoder/Dockerfile <<'DOCKERFILE'
FROM debian@sha256:8aa5a7bf5a1955bddbe7d74fcdd0b91ab30e74362a8b73af672b0481b35b44a0
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg=7:7.1.6-0+deb13u1 time=1.9-0.2 && rm -rf /var/lib/apt/lists/*
DOCKERFILE
docker build --platform linux/amd64 -t tripventory-motion-spike:7.1.6 /tmp/tripventory-motion-encoder
TRIPVENTORY_MOTION_ENCODER_IMAGE=tripventory-motion-spike:7.1.6 \
  ./gradlew :composeApp:jvmTest --rerun --tests '*MotionRenderer*'
```

Binary SHA-256 values in the tested Debian build

- `ffmpeg` `51ed6e2755d9e0a99607670e0783784be02bde417c933e7fc41ec5693b450983`
- `ffprobe` `026397cbb06826b42acfaf121526b77b4b08645ef4dd394a43ac0d0b8233f5b1`

The candidate uses Debian `libx264-164` `2:0.164.3108+git31e19f9-2+b1`.

## Benchmark results

Reference runner used Linux x86-64 on an AMD EPYC 9V74, a two-vCPU workspace quota, 8 GiB workspace memory, Java 21 and Docker 29.9.2. The timings cover drawing, streaming and encoding through receipt of the finished MP4. Peak RSS is measured separately for the test JVM (`/proc/self/status` high-water mark, cumulative in the worker) and FFmpeg (`time`).

| Clip | Frames | Render and encode | JVM peak RSS | FFmpeg peak RSS | MP4 size |
| --- | ---: | ---: | ---: | ---: | ---: |
| 360 × 640, 3 s | 90 | 7.7 s | 297 MiB | 92 MiB | 16,257 bytes |
| 1080 × 1920, 30 s | 900 | 57.6 s | 323 MiB | 297 MiB | 369,938 bytes |

Both clips passed the probe and decoded swatch checks, and all 90 preview frames matched the offscreen pixels. The 30-second fixture fitted the provisional 90-second, 1 GiB and 40 MB budgets on this runner. An earlier run took 56.0 s for the same 30-second clip. Production story mixes and more trials are needed for a p95 estimate and a realistic size envelope.
