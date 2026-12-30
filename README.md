# Neykoor Files

Gestor de archivos para Android 8.0 o superior.

## Funciones

- Almacenamiento interno y SD con barra de uso
- Categorías: imágenes, videos, audio, documentos, APK, comprimidos, descargas y recientes
- Copiar, cortar, pegar, renombrar, eliminar y compartir, con selección múltiple
- Comprimir y extraer ZIP
- Búsqueda, orden, archivos ocultos, favoritos y miniaturas
- Tema claro y oscuro
- Aviso de nuevas versiones desde GitHub Releases

## Subir a GitHub

1. Crea un repositorio vacío llamado `neykoor-files`.
2. En `Settings > Secrets and variables > Actions` crea los secretos `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` y `KEY_PASSWORD`.
3. Sube el proyecto:

```sh
git init -b main
git add .
git commit -m "Neykoor Files"
git remote add origin https://github.com/Neykoor/neykoor-files.git
git push -u origin main
```

Cada push a `main` ejecuta las pruebas, firma el APK y lo publica en `Releases` como `1.0.N`.

Si los secretos se crean después del primer push, abre `Actions > APK firmado > Run workflow`.

## Actualizaciones

Android solo instala una versión encima de otra si ambas usan la misma firma y el `versionCode` no baja. Guarda una copia del archivo `.jks` y de la contraseña fuera del repositorio. Si se pierden, habrá que desinstalar la app para instalar versiones nuevas.

El `versionCode` es el número de ejecución del workflow. No renombres ni recrees `build.yml` después de publicar, porque el contador puede reiniciarse.

El botón `Buscar actualizaciones` consulta las releases públicas. En un repositorio privado no funcionará.

## Compilar en local

Crea `keystore.properties` en la raíz, que ya está excluido de git:

```properties
KEYSTORE_FILE=/ruta/neykoor-files.jks
KEYSTORE_PASSWORD=...
KEY_ALIAS=neykoorfiles
KEY_PASSWORD=...
```

Con Gradle 8.14.9 y el SDK 35: `gradle assembleRelease`.
