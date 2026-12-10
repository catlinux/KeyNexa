# ADR-0016: Editar códigos de doble factor (TOTP) e importarlos desde Google Authenticator

[English](../../decisions/0016-totp-editing-and-import.md) | [Español](0016-totp-editing-and-import.md)

- **Estado:** Aceptada (2026-12-09; el titular eligió la respuesta recomendada en los dos puntos abiertos: escanear con la cámara el 2026-11-02, el código en la lista de entradas el 2026-12-09)
- **Fecha:** 2026-11-02
- **Amplía:** el soporte de TOTP en solo lectura de `core/vault` (`Totp.kt`); el [ADR-0010](0010-in-app-password-keypad.md) y el [ADR-0012](0012-windows-desktop-client.md) para las pantallas
- **Añade:** la amenaza T30 del [modelo de amenazas](../THREAT_MODEL.md)

## Contexto

KeyNexa ya muestra, en solo lectura, el código de un solo uso de una entrada que lo tenga: un campo `otp` de KeePassXC (un URI `otpauth://totp/...`) o los campos de KeeTrayTOTP (`TOTP Seed`, `TOTP Settings`). No puede añadir, cambiar ni quitar un código, y no lee los campos que escribe el propio KeePass 2.47+ (`TimeOtp-*`). El titular quiere pasar todos sus códigos de Google Authenticator a KeyNexa (2026-11-02), en el móvil y en el escritorio.

Un secreto TOTP es tan sensible como una contraseña: quien lo tiene genera los códigos para siempre, hasta que se rehace el doble factor de la cuenta. Un código QR que lo lleva es el mismo secreto en forma de imagen, y una exportación de Google Authenticator los lleva **todos** a la vez.

Restricciones:

- La bóveda sigue siendo KDBX estándar: KeePassXC, KeePassDX y Keepass2Android deben seguir leyendo los códigos que escribe KeyNexa.
- Ningún secreto, URI, contenido de un QR ni fotograma de la cámara se registra nunca, se escribe en un archivo temporal ni se conserva al cerrar la pantalla.
- La variante `offline` sigue sin el permiso `INTERNET`; nada de esto necesita la red.
- Sin SDK propietarios (Google ML Kit no es una opción: sus modelos no son software libre).

## Opciones

### Dónde se guarda el código

1. **El campo `otp` con un URI `otpauth://totp/`, protegido**, como lo escribe KeePassXC. Lo leen KeePassXC, KeePassDX y Keepass2Android.
2. **Los campos `TimeOtp-*` de KeePass 2.47+.** Los lee el propio KeePass; pocos clientes móviles los escriben.
3. **Los dos.** Dos copias del mismo secreto que pueden divergir tras editar en otra app.

### Cómo entra el secreto

1. **Pegar un enlace `otpauth://` o escribir el secreto Base32** (con ajustes avanzados: algoritmo, dígitos, periodo). Funciona en todas partes, sin dependencias nuevas.
2. **Escanear el QR con la cámara** (Android): necesita el permiso `CAMERA`, una biblioteca de cámara (CameraX, Apache-2.0) y un decodificador de QR (ZXing core, Apache-2.0, Java puro).
3. **Leer el QR de un archivo de imagen** (una captura), en las dos plataformas, con el mismo decodificador: sin cámara, pero la captura es el secreto y puede quedarse en la galería.

### Importar desde Google Authenticator

La exportación «Transferir cuentas» de Google Authenticator muestra uno o varios QR con un URI `otpauth-migration://offline?data=...`: un mensaje de Protocol Buffers con todas las cuentas (secreto, nombre, emisor, algoritmo, dígitos, tipo). Google no documenta el formato; se conoce por proyectos de código abierto que lo leen, así que hay que analizarlo a la defensiva.

1. **Decodificarlo con un lector pequeño, estricto y escrito a mano** de los pocos campos protobuf que usa (solo varints y campos con longitud, con límites de tamaño), en `core/vault`.
2. **Añadir el runtime de protobuf.** Una dependencia grande para cinco campos.
3. **Sin importación:** el usuario vuelve a dar de alta cada cuenta a mano. Seguro, pero con muchas cuentas no es práctico.

## Decisión

1. **Almacenamiento: opción 1.** KeyNexa escribe solo el campo protegido `otp` con un URI `otpauth://totp/` (`issuer`, `secret` y `algorithm`, `digits`, `period` cuando no son los valores por defecto). **Lee** los tres formatos (`otp`, KeeTrayTOTP y `TimeOtp-*`, en ese orden). Guardar un código quita los otros formatos de la entrada, para que una entrada nunca tenga dos secretos distintos. Quitar el código los quita todos. Las versiones anteriores del historial de la entrada conservan el secreto antiguo, como con una contraseña; el historial se puede vaciar.
2. **Entrada: las tres opciones**, todas a elección del usuario dentro del editor de la entrada:
   - pegar un enlace o escribir el secreto, en las dos plataformas;
   - escanear con la cámara en Android, en las dos variantes. `CAMERA` se pide solo cuando el usuario pulsa *Escanear*, los fotogramas se analizan en memoria y nunca se guardan, y el escáner se cierra en cuanto lee un código válido;
   - abrir un archivo de imagen, en las dos plataformas, con un recordatorio de borrar la captura después.
   El editor muestra el emisor y la cuenta, los ajustes y una vista previa en vivo del código actual antes de guardar, para detectar un secreto erróneo antes de que sustituya al anterior. Tras pegar, Android vacía el portapapeles si todavía contiene el enlace.
3. **Importación: opción 1**, desde una acción de la bóveda *Importar de Google Authenticator*. El usuario escanea o abre cada QR de la exportación (el contador del lote indica cuántos faltan). KeyNexa lista las cuentas encontradas. Para cada una el usuario elige: añadirla a una entrada existente (sugerida comparando emisor y cuenta con títulos, URL y usuarios de las entradas, nunca aplicada sin confirmar), crear una entrada nueva en el grupo que elija, u omitirla. Todo se guarda de una vez, y nada se escribe hasta que el usuario confirma. Las cuentas HOTP y los algoritmos desconocidos (MD5) se listan como no admitidos y se omiten. El lote decodificado vive solo en memoria y se descarta al cerrar la pantalla.
4. **Dependencias:** ZXing `core` (decodificar QR, Apache-2.0) en un módulo nuevo de JVM puro, `core/qr`, y CameraX (Apache-2.0) solo en la app de Android. Las dos se registran con su licencia verificada en [DEPENDENCIES_AND_LICENSES](../DEPENDENCIES_AND_LICENSES.md) y CREDITS antes de usarlas.
5. **Amenaza T30:** guardar el segundo factor en la misma bóveda que la contraseña significa que quien abra la bóveda tiene los dos. La app lo dice una vez, en la sección TOTP del editor, y sugiere dejar las cuentas más importantes (el correo principal, por ejemplo) en un autenticador aparte.

### Puntos que decidió el titular

1. Escanear con la cámara en Android, que añade el permiso `CAMERA` a las dos variantes (recomendado: sí, pedido solo al pulsar *Escanear*; la alternativa es solo archivos de imagen y enlaces). **Decidido: sí (2026-11-02).**
2. Si el código de un solo uso se muestra también en la lista de entradas, junto al título (recomendado: ahora no; primero el editor y la importación). **Decidido: ahora no (2026-12-09).** Reabierto el 2026-12-10 y sustituido por el [ADR-0017](0017-codes-screen.md): una pantalla de códigos aparte, que se abre solo con la huella.

## Consecuencias

- Los códigos que escribe KeyNexa se abren en KeePassXC y en los clientes móviles de KeePass; también se muestran los que escribe KeePass 2.
- La app de Android gana el permiso `CAMERA` (si se acepta el punto 1) y dos dependencias Apache-2.0; el escritorio gana solo ZXing core.
- El lector de la migración de Google Authenticator es código nuevo que maneja a la vez todos los secretos del usuario: tiene pruebas con contenidos de forma real construidos en las pruebas, entradas mal formadas y truncadas, campos demasiado grandes y fuzzing, y una revisión de seguridad antes de publicarse.
- Los usuarios pueden dejar Google Authenticator. Su doble factor pasa a depender de la bóveda y de sus copias, lo que el modelo de amenazas documenta como T30.
