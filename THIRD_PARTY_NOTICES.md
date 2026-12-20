# Third-party notices

VOLT AutoScan includes no bundled third-party application source code, icons, vehicle artwork or fonts. The launcher/notification icon, all navigation icons and the 22 vehicle illustration VectorDrawables are original drawings in this repository.

The bundled vehicle catalogue (`app/src/main/assets/vehicle_catalog_v1.json`) is compiled from public manufacturer/public specification listings and public specification references; provenance is recorded in the asset metadata (`THIRD_PARTY` / sources). NHTSA vPIC is noted only as a non-bundled supplementary cross-reference and is not the sole source for Indian entries. No VIN database dump or scraped third-party artwork is bundled.

## USB serial driver reference

The pure-Kotlin/Java USB serial chipset drivers in
`core-obd/src/main/java/com/volt/autoscan/obd/UsbSerialDrivers.kt` (CDC ACM, FTDI, CP210x and
CH340/CH341) are original Kotlin implementations whose protocol constants and control-transfer
sequences are based on public chip documentation and the MIT-licensed
[`usb-serial-for-android`](https://github.com/mik3y/usb-serial-for-android) reference project.
No Java source files from that project are bundled, and no third-party USB library or native
library is linked; the app contains no native `.so` libraries.

```
MIT License

Copyright (c) 2011-2013 Google Inc.
Copyright (c) 2013 mike wakerly <opensource@hoho.com>

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

## Build-time and runtime libraries

The app builds against and depends on the following libraries, each distributed under its own license (see the upstream projects for full license texts):

- Kotlin standard library, kotlinx.coroutines (Apache License 2.0)
- AndroidX Core KTX, AppCompat, Fragment KTX, Activity KTX, Lifecycle, RecyclerView, ConstraintLayout (Apache License 2.0; ConstraintLayout is included transitively by Material/tooling and pinned to 2.2.0)
- Material Components for Android (Apache License 2.0)
- Android Room runtime/compiler (Apache License 2.0)
- JUnit 4 for unit tests (Eclipse Public License 1.0)
- Android Gradle Plugin, Gradle (Apache License 2.0)

No ads, analytics, cloud, crash-reporting or paid APIs are used.
