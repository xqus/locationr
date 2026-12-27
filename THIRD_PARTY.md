# Licenses

Locationr's own code is under the MIT License, see `LICENSE`. Everything in `recorder/` is under
the Eclipse Public License 1.0 instead, see `recorder/LICENSE.md`.

## The recorder

`recorder/` is a changed version of the recording service, location client and filters of
[OwnTracks for Android](https://github.com/owntracks/android), together with the small interface
that the app uses to control it. It is a separate module: the app calls it, and no OwnTracks code is
in `app/`. Keep it that way, and put any further code taken from OwnTracks in `recorder/`.

- Changed files say so at the top.
- Whoever gets the app must be told how to get this source, also when they only get the APK. The
  About screen links to it.
- The contributors to OwnTracks give no warranty and accept no liability. Terms of Locationr that
  differ from the Eclipse Public License are offered by Locationr alone.

## Libraries in the app

| Library | License | Text in `app/src/main/assets/licenses` |
| --- | --- | --- |
| AndroidX, Jetpack Compose, CameraX | Apache 2.0 | `apache-2.0.txt` |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Apache 2.0 | `apache-2.0.txt` |
| ZXing, OkHttp, Okio, Gson, Guava, Dagger, Timber | Apache 2.0 | `apache-2.0.txt` |
| Jakarta Dependency Injection | Apache 2.0 | `apache-2.0.txt` |
| MapLibre Native, MapLibre Gestures and what they contain | BSD 2-Clause and others | `maplibre.txt` |
| libyuv, inside CameraX | BSD 3-Clause | `other.txt` |
| Checker Framework qualifiers | MIT | `other.txt` |

OkHttp contains the [Public Suffix List](https://publicsuffix.org/list/public_suffix_list.dat),
under the [Mozilla Public License 2.0](https://mozilla.org/MPL/2.0/).

## Fonts

Bricolage Grotesque, Figtree and DM Mono, each under the SIL Open Font License 1.1.

## Data

- Borders of the world: [Natural Earth](https://www.naturalearthdata.com), public domain.
- Names of places: [GeoNames](https://www.geonames.org),
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Selected and simplified.
- Fylker and kommuner: © [Kartverket](https://www.kartverket.no),
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), by way of
  [robhop/fylker-og-kommuner](https://github.com/robhop/fylker-og-kommuner). Simplified.
- Place lists, in `lists/`: each file names its source and license at the top. The peaks are from
  [GeoNames](https://www.geonames.org), CC BY 4.0. The landmarks are under the
  [Open Database License](https://opendatacommons.org/licenses/odbl/1-0/), with data from
  [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, GeoNames and
  [Overture Maps](https://overturemaps.org).
- Map images, loaded while the map is open: [OpenFreeMap](https://openfreemap.org),
  © [OpenMapTiles](https://openmaptiles.org), data from
  [OpenStreetMap](https://www.openstreetmap.org/copyright) under the Open Database License.
