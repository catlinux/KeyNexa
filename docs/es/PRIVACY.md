# Privacidad

[English](../PRIVACY.md) | [Español](PRIVACY.md)

KeyNexa es local-first: tu bóveda es un archivo que te pertenece. El proyecto no tiene servidores propios ni recoge telemetría. Esta página describe exactamente qué hace cada variante con tus datos.

## La variante `offline`

- No solicita el permiso `INTERNET` y nunca accede a la red.
- Nada sale de tu dispositivo. No hay cuenta, ni analíticas, ni informes de fallos.

## La variante `cloud`

- Solo envía algo después de que leas y aceptes la pantalla de consentimiento.
- Qué envía: **solo una copia cifrada del archivo de tu bóveda** (`.kdbx`), tal cual está en disco. La contraseña maestra, el archivo de clave, las claves derivadas y el contenido descifrado nunca salen del dispositivo.
- A dónde va: **solo al servicio en la nube que tú elijas y configures** (por ejemplo un contenedor compatible con S3). KeyNexa no tiene servidores propios.
- Para qué: para guardar copias de seguridad de la bóveda y, más adelante, para sincronizar entre tus dispositivos.
- No se envían estadísticas, ni identificadores de publicidad, ni informes de fallos de terceros.

## Buscar actualizaciones (Windows y la variante `cloud` de Android)

- Está desactivado hasta que respondes una pregunta única (y se puede desactivar en Ajustes). La variante `offline` de Android nunca lo hace: no tiene permiso de red.
- Qué hace, como mucho una vez al día: lee un pequeño archivo de texto firmado (`keynexa-update.txt` y su firma) del repositorio del proyecto en GitHub. Si hay una versión más nueva y aceptas, descarga el instalador (el MSI en Windows, el APK en Android) de las publicaciones del proyecto en GitHub. En Android el instalador del sistema siempre te pide confirmar, y la app necesita además el ajuste del sistema que le permite instalar apps (el permiso `REQUEST_INSTALL_PACKAGES`, solo en la compilación `cloud`).
- Qué ve GitHub: tu dirección IP, la hora y la versión de la app (`KeyNexa/<versión>` como agente de usuario). No se envía nada más: ninguna bóveda, ningún identificador, ninguna estadística.
- Qué comprueba antes de instalar: la firma del archivo de texto con la clave de actualizaciones del proyecto que lleva la app, y luego el tamaño y el SHA-256 del instalador. En Android comprueba además que el APK descargado es el propio KeyNexa, con la versión que prometía el archivo firmado y el mismo certificado de firma que la app instalada. Lo que no coincide se ignora, y nunca instala una versión más antigua.

## La cámara (Android, las dos variantes)

- El permiso `CAMERA` solo se pide cuando pulsas *Escanear QR* en el editor del código de doble factor. Si lo rechazas, nada más cambia: puedes seguir pegando un enlace, escribiendo el secreto o abriendo una imagen.
- Los fotogramas de la cámara se analizan en memoria para encontrar un código QR. Nunca se guardan, se enseñan a nadie ni se envían a ningún sitio (la variante `offline` no tiene permiso de red), y el escáner se cierra en cuanto lee un código válido.
- Una imagen que abres para leer un código QR se lee en memoria y no se copia; borra el original (por ejemplo una captura) cuando la hayas usado.

## Qué se guarda en tu dispositivo

- Las credenciales de la nube que configures, cifradas con una clave AES-256-GCM no exportable del Android Keystore, en almacenamiento privado de la aplicación excluido de la copia de seguridad de Android.
- Un número de versión que registra que aceptaste el texto del consentimiento. No se guarda nada más sobre ti.
- Si activas *Códigos con huella* para una bóveda, una copia cifrada solo con los códigos de doble factor de esa bóveda (sin contraseñas ni otros datos), cifrada con una clave del Android Keystore que pide la huella en cada uso, en almacenamiento privado de la aplicación excluido de la copia de seguridad de Android.
- Si activas *Códigos con Windows Hello* para una bóveda, una copia cifrada solo de los códigos de doble factor de esa bóveda, en `%LOCALAPPDATA%\KeyNexa\codes`, cuya llave privada está sellada con una llave derivada de una firma de Windows Hello.

## Cómo borrarlo

- **Desconectar y borrar**, en Ajustes, borra las credenciales de la nube y la marca del consentimiento de este dispositivo. Las copias ya subidas no las borra KeyNexa: bórralas desde el propio servicio en la nube.
- Desactivar *Códigos con huella* en Ajustes borra la copia de los códigos y su clave.
- Desactivar *Códigos con Windows Hello* en Ajustes borra la copia de los códigos y su llave.
- Desinstalar KeyNexa elimina todos sus datos privados, incluidas las credenciales cifradas y la marca del consentimiento.

## Contacto

Las dudas o peticiones sobre privacidad se pueden plantear en el repositorio del proyecto: <https://github.com/catlinux/KeyNexa>.
