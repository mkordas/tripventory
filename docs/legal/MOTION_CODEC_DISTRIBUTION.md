# Motion codec and distribution rights dossier

TV-544 records the Linux desktop candidate and the evidence TV-547 needs for owner and qualified legal review. OD-16 approves investigation of an isolated Debian FFmpeg process with libx264. TV-547 governs production activation and redistribution. TV-540 separately qualifies the exact build for native 4K/60. [Owner decisions](../architecture/OWNER_DECISIONS.md) · [Local export contract](../architecture/MOTION_LOCAL_EXPORT.md)

## Candidate and verified evidence

The reference is the TV-501 Linux amd64 development build. It ran FFmpeg with `--enable-gpl` and without `--enable-nonfree` as a child process with a fixed command, network access disabled, and limited scratch space. It encoded silent H.264 in MP4 at 1080p/30. The intended desktop release profiles are 2160 × 3840 and 2160 × 2700 at 60 fps, with no audio track. [TV-501 reproduction and results](../architecture/MOTION_RENDERER_DECISION.md)

| Input | Exact reference | Evidence |
| --- | --- | --- |
| Base | Debian Linux amd64 image pinned at `sha256:8aa5a7bf5a1955bddbe7d74fcdd0b91ab30e74362a8b73af672b0481b35b44a0` | [TV-501 Dockerfile](../architecture/MOTION_RENDERER_DECISION.md#reproduction) |
| FFmpeg | Binary and source version `7:7.1.6-0+deb13u1`, upstream tag `n7.1.6` | [Debian amd64 package](https://deb.debian.org/debian/pool/main/f/ffmpeg/ffmpeg_7.1.6-0+deb13u1_amd64.deb) · [Debian source manifest](https://deb.debian.org/debian/pool/main/f/ffmpeg/ffmpeg_7.1.6-0+deb13u1.dsc) · [Upstream build licence](https://raw.githubusercontent.com/FFmpeg/FFmpeg/n7.1.6/LICENSE.md) |
| x264 | `libx264-164` binary `2:0.164.3108+git31e19f9-2+b1`, `x264` source `2:0.164.3108+git31e19f9-2` | [Debian amd64 package](https://deb.debian.org/debian/pool/main/x/x264/libx264-164_0.164.3108+git31e19f9-2+b1_amd64.deb) · [Debian source manifest](https://deb.debian.org/debian/pool/main/x/x264/x264_0.164.3108+git31e19f9-2.dsc) |
| Development measurement | Debian `time=1.9-0.2` | [TV-501 Dockerfile](../architecture/MOTION_RENDERER_DECISION.md#reproduction) |

On 2026-12-12, package control records and both Debian source manifests confirmed the versions above. Extracting the two binary packages with `dpkg-deb -x` reproduced the TV-501 executable hashes and identified the x264 shared library. Each package includes a copyright file under `/usr/share/doc/<package>/copyright`. Debian identifies the default FFmpeg binaries as GPL-2.0-or-later and the main x264 code as GPL-2.0-or-later, with additional component-specific notices.

| Extracted file | SHA-256 |
| --- | --- |
| `usr/bin/ffmpeg` | `51ed6e2755d9e0a99607670e0783784be02bde417c933e7fc41ec5693b450983` |
| `usr/bin/ffprobe` | `026397cbb06826b42acfaf121526b77b4b08645ef4dd394a43ac0d0b8233f5b1` |
| `usr/lib/x86_64-linux-gnu/libx264.so.164` | `2965dc6471b4f72884fa17fc9c9ff8f43b604a0c6d7a2364ff40040e7181d9f6` |

To reproduce the package evidence, download the linked packages, run `dpkg-deb -f <package.deb> Package Architecture Version Source`, extract each into a separate directory, and run `sha256sum` on the listed files. Compare the source names and versions with the `Source` and `Version` fields in the linked manifests. The TV-501 Dockerfile resolved dependencies from a live APT index. Reproducing the complete production build requires an immutable APT snapshot or retained signed package inputs, resolved library versions including `libavcodec61`, resulting artifact hashes, and the final image digest if packaged as an image. Capture `ffmpeg -version`, `ffmpeg -buildconf`, and the selected encoder and muxer from that artifact. Reconcile this record with TV-540 evidence after any build change.

## Software notices and corresponding source

The FFmpeg build enables GPL components including libx264. A distributor of covered binaries must preserve applicable copyright and licence notices and provide complete corresponding source by a method permitted by the applicable GPL terms. For GPLv2, §3 covers the source paths, including equivalent source download access from the same place for network distribution or a qualifying written offer valid for at least three years. The source bundle must match the shipped binaries and include the Debian upstream tarballs, Debian patches, any Tripventory patches, and the scripts used to control compilation and installation. Include applicable source and notices for dependencies and base-image layers in the shipped inventory. A link to upstream FFmpeg alone leaves out Debian's build and patch inputs. [FFmpeg GPLv2 text](https://raw.githubusercontent.com/FFmpeg/FFmpeg/n7.1.6/COPYING.GPLv2)

Record which party delivers every copy. Counsel should review the actual installer, image, isolated process interface, and distribution terms to determine whether the application and encoder are separate works or a combined work. Review whether store or installer terms impose restrictions that conflict with recipients' GPL rights. Test retrieval of the applicable notices and matching source from the release channel before approval.

| Delivery or use | Questions for TV-547 |
| --- | --- |
| Internal development with synthetic clips | Record who receives binaries or fixture images. Private execution and internal modifications differ from delivering copies to recipients outside the organization. Review patent use separately. |
| Customer installs Debian FFmpeg independently | Document the supported package and how Tripventory detects it. Review who distributes the encoder. Reassess if Tripventory automates the download or installs, caches, mirrors, or supplies any copy. |
| Tripventory delivers an installer, bundled helper, hosted download, container image, or update | Inventory every artifact and distributor. Treat separation into its own download or registry as a delivery channel that needs review. Verify notices, corresponding-source delivery, and any conditions imposed by signing, updates, or stores. |
| User saves or shares the resulting MP4, or Tripventory publishes an editorial clip | Treat the exported video and the encoder software as distinct artifacts. Review AVC product and video-use terms for local creation, personal sharing, promotional publication, and any paid video distribution. Assess content and platform rights separately. |

## H.264 patent and jurisdiction review

Software copyright permissions and H.264/AVC patent rights are separate. Ask qualified counsel to map applicable patent claims, expiry dates, pool terms, rights outside pools, and any supplier or platform coverage to the exact encoder, distribution method, and video uses. Ask whether obligations attach to Tripventory, a distributor, a platform, or the video publisher, and whether any applicable terms can coexist with the software licence. Record the evidence date, relevant agreement versions, fees or reporting duties if applicable, and who owns compliance. [Via LA AVC licensing](https://www.via-la.com/licensing-2/avc-h-264/)

The owner has yet to select release territories and channels. Start the review with the United States, the United Kingdom, and each intended EEA market, then include every other territory where the app, an encoder download, or Tripventory's own video publication would be available. Review public web or registry access as part of that reach. Record any country exclusions and how the channel enforces them. An independent native macOS or Windows candidate would also need platform and store terms for the selected channel. [Apple App Store guidelines](https://developer.apple.com/app-store/review/guidelines/) · [Microsoft Store policies](https://learn.microsoft.com/en-us/windows/apps/publish/store-policies)

## Alternatives and optional browser export

| Candidate | Review scope |
| --- | --- |
| LGPL-configured FFmpeg with OpenH264 | Pin and inspect the full configuration and dependency set. Review LGPL notices, source and relinking rights as applicable, the OpenH264 source licence, and the terms of the exact binary's supplier. Cisco-provided binary terms must be checked independently for coverage and redistribution conditions. A self-built binary or a commercial x264 copyright licence requires its own patent analysis. Repeat the 4K/60 qualification for any substitute. [OpenH264 source licence](https://raw.githubusercontent.com/cisco/openh264/v2.6.0/LICENSE) · [Cisco binary terms](https://www.openh264.org/BINARY_LICENSE.txt) |
| OS-native H.264 API | Review codec availability for the exact OS and hardware, vendor terms, and coverage for the application and resulting videos. Qualify output dimensions, cadence, color, and sharing independently on each target. |
| Different codec or container | Requires product approval and a new review of licence and patent terms, media compatibility, and target sharing platforms. The current desktop output contract is silent H.264 MP4. |
| Browser WebCodecs with local MP4 muxing | TV-543 must verify the exact AVC configuration on the target browser and OS. WebCodecs produces encoded chunks. TV-543 must also identify a local MP4 muxing implementation and review its version, licence, notices, transitive code, and any obligations for code served to the browser. Review browser or OS encoder terms and AVC rights separately. No muxer or browser adapter is selected. TV-546 depends on applicable TV-547 clearance. [W3C AVC codec registration source](https://github.com/w3c/webcodecs/blob/main/avc_codec_registration.src.html) |

Android and iOS initially ship vector playback. Later personal export under TV-550–554 requires its own native encoder, app-store and system-share review.

## TV-547 sign-off checklist

- [ ] Record the exact qualified encoder, build flags, dependency inventory, signed inputs, and artifact digests for every OS and architecture in scope. Match these against the TV-540 qualification or equivalent evidence for an independently reviewed candidate.
- [ ] Identify the distribution parties, channels, territories, permitted video uses, and applicable platform terms. Record the owner decision for any exclusions.
- [ ] Obtain qualified review of the software-licence boundary and AVC patent and video-use terms. Record approval, obligations, funding decisions where applicable, and when review must be renewed.
- [ ] Verify channel-specific notices, source or written offer, retention responsibility, and access to source matching the downloadable artifact. Capture any separate browser muxer or native platform review.
- [ ] Obtain owner approval for the specific production activation and redistribution scope. TV-547 remains externally required until these items are resolved.
