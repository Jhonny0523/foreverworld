# Miscolandia Forever World — Resource Pack Musical

Este paquete contiene **8 pistas instrumentales estilo Minecraft / caja musical / piano fieltro** que el servidor reproduce automáticamente según la temporada (`/temporada`) o evento (`/evento`):

| ID (`sounds.json`) | Archivo `.ogg` | Cuándo suena |
| --- | --- | --- |
| `music.navidad_alegre` | `navidad_alegre.ogg` | Diciembre / Nochebuena (estilo *All I Want for Christmas* instrumental) |
| `music.noche_de_paz` | `noche_de_paz.ogg` | Diciembre / Novena / Velitas (*Noche de Paz / Silent Night*) |
| `music.el_tamborilero` | `el_tamborilero.ogg` | Diciembre / Novena (*El Tamborilero*) |
| `music.jingle_bells` | `jingle_bells.ogg` | Diciembre / Nochebuena (*Jingle Bells + We Wish You a Merry Christmas*) |
| `music.villancico_novena` | `villancico_novena.ogg` | Novena de Aguinaldos (*Tutaina + Campana sobre Campana*) |
| `music.velitas_ambiente` | `velitas_ambiente.ogg` | Noche de Velitas / Aurora / Vigilia Estelar |
| `music.halloween_misterio` | `halloween_misterio.ogg` | Halloween / Luna de Sangre / Eclipse |
| `music.fiesta_colombia` | `fiesta_colombia.ogg` | 20 de Julio / Año Nuevo / Carnaval / Amor y Amistad |

## ¿Quieres usar canciones MP3/OGG propias en el futuro?
1. Coloca tus audios personalizados en `resourcepack/custom/` con el nombre exacto de la pista, por ejemplo:
   - `resourcepack/custom/noche_de_paz.mp3`
   - `resourcepack/custom/navidad_alegre.mp3`
   - `resourcepack/custom/el_tamborilero.ogg`
2. Ejecuta:
   ```powershell
   python resourcepack/build_pack.py
   ```
3. El script convierte cualquier pista de `custom/` a OGG Vorbis estéreo optimizado, reconstruye `resourcepack/miscolandia-pack.zip` e imprime el nuevo `resource-pack-sha1`.
4. Copia ese SHA-1 a `local-server/server.properties` y haz `git push` para que todos descarguen el nuevo pack automáticamente al entrar.
