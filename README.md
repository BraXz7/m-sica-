# MiMusica

Reproductor de música local (sin servidores) con diseño inspirado en Apple Music:
fondo animado con los colores de la portada, reproductor a pantalla completa,
letras sincronizadas (.lrc), mini reproductor y reproducción en segundo plano.

## Cómo obtener el APK con GitHub
1. Sube todo este proyecto a un repositorio nuevo en GitHub (rama `main`).
2. Ve a la pestaña **Actions** → workflow **Build APK** (corre solo al subir; también con "Run workflow").
3. Cuando termine (~5 min), entra a la ejecución y descarga **MiMusica-APK** (es un zip con `app-debug.apk`).
4. Instala el APK en tu Android (permite "instalar apps desconocidas").

## Uso
- Primera vez: toca **Elegir carpeta de música** y selecciona tu carpeta.
- Letras: pon un archivo `.lrc` con el mismo nombre que la canción en la misma carpeta
  (`Cancion.mp3` + `Cancion.lrc`).
