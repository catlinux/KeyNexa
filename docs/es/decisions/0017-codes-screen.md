# ADR-0017: Una pantalla de códigos que se abre solo con la huella, desde una copia aparte de los códigos de doble factor

[English](../../decisions/0017-codes-screen.md) | [Español](0017-codes-screen.md)

- **Estado:** Aceptada (2026-12-10, el titular eligió la opción B)
- **Fecha:** 2026-12-10
- **Sustituye:** el punto 2 del [ADR-0016](0016-totp-editing-and-import.md) (el código en la lista de entradas)
- **Amplía:** el [ADR-0006](0006-biometric-unlock.md) (desbloqueo biométrico) y el [ADR-0014](0014-windows-hello-quick-unlock.md) (Windows Hello)
- **Añade:** la amenaza T31 del [modelo de amenazas](../THREAT_MODEL.md)

## Contexto

Desde la 1.20.0, KeyNexa guarda los códigos de doble factor (TOTP) dentro de las entradas de la bóveda, y cada código se ve en su propia entrada. El titular ha sacado sus códigos de Google Authenticator y quiere la misma costumbre que allí (2026-12-10): abrir una pantalla con todos los códigos, buscar el que pide una web y copiarlo. Quiere que esa pantalla se abra con la huella (en el escritorio, con Windows Hello: PIN, huella o rostro) cada vez, y **nunca** con la contraseña maestra, demasiado larga para escribirla por un código. Eso debe valer también cuando el desbloqueo biométrico vuelve a pedir la contraseña (cada 7 días por defecto).

La bóveda debe conservar su protección: pasados esos 7 días, una huella no debe abrir las contraseñas.

Restricciones:

- El archivo de la bóveda sigue siendo KDBX estándar; nada de la pantalla de códigos va dentro.
- Ningún secreto, URI `otpauth` ni código se registra nunca, se escribe en claro en un archivo temporal ni se pone en `toString`.
- La variante `offline` sigue sin el permiso `INTERNET`.
- Sin dependencias nuevas: bastan el Android Keystore, `BiometricPrompt` y la JCA que ya se usan.

## Opciones

### A. La misma llave biométrica, sin la regla de los 7 días para la pantalla de códigos

La huella desbloquea la bóveda entera como hoy (ADR-0006) y, si se abre desde *Códigos*, no se vuelve a pedir la contraseña y la app solo muestra los códigos.

- Sencilla: ningún almacén nuevo.
- Pero pasados los 7 días la huella sigue dando la clave maestra a la app, así que la regla se queda en apariencia: solo las pantallas mantienen las contraseñas fuera de la vista, y un fallo en ellas lo enseña todo.

### B. Una copia cifrada aparte que solo tiene los códigos

Cada vez que la bóveda está abierta, KeyNexa escribe una copia de sus códigos de doble factor, y nada más, cifrada para una llave del hardware que exige una biometría fuerte en cada uso. La pantalla de códigos descifra esa copia y nunca toca la bóveda.

- La separación la da el cifrado: la huella abre la copia, nunca la bóveda.
- Es una segunda copia de los secretos en el dispositivo, que puede ir por detrás de la bóveda: un código añadido en otro equipo aparece después de abrir la bóveda una vez en este.

### C. Sin pantalla de códigos fuera de la bóveda abierta

La pantalla de códigos solo existe dentro de una bóveda desbloqueada (con la huella dentro de los 7 días; si no, con la contraseña).

- Nada nuevo que proteger, pero no hace lo que pidió el titular.

## Decisión

**Opción B**, a elección del usuario y por bóveda, primero en Android y después en el escritorio.

### Qué tiene la copia

Por cada entrada de la bóveda que tenga un código de doble factor legible y no esté en la papelera: el id de la entrada, su título, su usuario, el emisor y la cuenta del código, el algoritmo, los dígitos, el periodo y el secreto. Además, el momento en que se escribió la copia. **Nada más**: ni contraseñas, ni URL, ni notas, ni campos personalizados, ni adjuntos, ni historial.

El formato es uno binario y pequeño que escribe y lee `core/vault` (`CodesSnapshot`), en Kotlin puro y con sus propias pruebas. Lleva un byte de versión y después campos precedidos de su longitud, y se lee de forma estricta con límites: como mucho 1000 códigos, un secreto de 1 a 128 bytes y textos de 512 caracteres como mucho en UTF-8 válido. Una copia mal formada se rechaza entera, nunca se lee a medias. Los secretos quedan en `ByteArray` y se ponen a cero cuando ya no hacen falta.

### Cómo se cifra (Android)

Cifrado en sobre, para que la copia se pueda renovar sin huella y solo se pueda leer con ella:

1. **Llave de los códigos:** un par de claves RSA-2048 por bóveda en el Android Keystore, con el alias `keynexa.codes.` más un hash de la ubicación de la bóveda (como `BiometricStore.aliasFor`, nunca la ubicación). Condiciones de la clave privada:
   - solo descifra;
   - `setUserAuthenticationRequired(true)`, con una autenticación para **cada** uso y solo `BIOMETRIC_STRONG` (sin el PIN de la pantalla de bloqueo como alternativa);
   - `setInvalidatedByBiometricEnrollment(true)` y `setUnlockedDeviceRequired(true)`;
   - StrongBox si el dispositivo lo tiene; si no, el TEE, como hace `BiometricKeys`.

   Relleno RSA-OAEP con SHA-256 y MGF1-SHA-1, la combinación que acepta cualquier Keystore.
2. **Escritura** (sin huella): una clave de datos AES-256 aleatoria y nueva, y un IV de 12 bytes. La copia se cifra con AES-GCM, con `KeyNexa codes v1` y el alias como datos asociados, y la clave de datos se envuelve con la clave **pública**, que no necesita autenticación. El archivo guarda la versión del formato, la clave de datos envuelta, el IV y el texto cifrado. La clave de datos y la copia en claro se ponen a cero en el acto.
3. **Lectura:** un `BiometricPrompt` con un `CryptoObject` sobre el cifrador de la clave privada desenvuelve la clave de datos, que descifra la copia; después la clave de datos se pone a cero.
4. **Dónde:** `noBackupFilesDir/codes/<alias>.codes`, fuera de las copias de seguridad, como los archivos del desbloqueo biométrico. Se sustituye de forma atómica: el texto cifrado nuevo va a un archivo del mismo directorio, que luego se renombra. Nunca se escribe nada en claro.

### Cuándo se escribe y se borra

- **Se escribe** mientras la bóveda está abierta y la opción activada:
  - después de cada desbloqueo, con la contraseña o con la huella;
  - después de cada guardado correcto;
  - después de recargar la bóveda porque el archivo ha cambiado.

  Fuera del hilo principal. Si falla, se queda la copia anterior y se muestra un aviso, nunca con valores.
- **Se activa** en *Ajustes → Códigos con huella* para la bóveda abierta. Solo se ofrece si el dispositivo tiene una biometría fuerte. Al activarla se crea la llave y se escribe la copia.
- **Se borra**, junto con su llave:
  - al desactivar la opción;
  - al quitar la bóveda de la lista;
  - cuando la llave deja de servir (huellas nuevas registradas o bloqueo de pantalla quitado: `KeyPermanentlyInvalidatedException`);
  - cuando la copia no se puede descifrar o leer.

  En los dos últimos casos, la app explica que hay que abrir la bóveda una vez con la contraseña maestra, y así se vuelve a escribir.
- **Independiente** del desbloqueo biométrico: ni lee ni alarga el momento en que se escribió la contraseña por última vez, y desactivar una opción no desactiva la otra.

### La pantalla de códigos

- **Accesos:**
  - un botón *Códigos* en la lista de bóvedas, cuando al menos una tiene copia;
  - un acceso directo *Códigos* en el icono de la app (pulsación larga);
  - *Códigos* en el menú de una bóveda abierta, que muestra la misma pantalla con los datos de la bóveda abierta, sin huella y sin necesidad de copia.
- **Abrir sin la bóveda:** la huella se pide **cada vez** que se abre la pantalla. Si varias bóvedas tienen copia, el usuario elige una primero. Si cancela, vuelve atrás.
- **Contenido:**
  - una fila por código, con el título, el emisor y la cuenta, el código actual y su cuenta atrás;
  - un campo de búsqueda;
  - al tocar una fila se copia el código, como recorte sensible que borra el temporizador del portapapeles (ClipboardGuard);
  - una línea dice cuándo se escribió la copia, para que se note si es antigua.

  No se edita ni se enlaza con la entrada: la bóveda sigue bloqueada.
- **Vida:** los códigos descifrados viven en memoria solo mientras la pantalla está delante. Al salir de ella, o si la app pasa a segundo plano, se ponen a cero y la pantalla se cierra, diga lo que diga el ajuste de bloqueo automático. La protección contra capturas sigue el mismo ajuste que el resto de la app.

### Escritorio

El mismo formato de copia y la misma pantalla, con Windows Hello en lugar de la huella. El ADR-0014 guarda su secreto de Hello solo en memoria, así que el escritorio necesita una llave persistente:

- un par de claves RSA en software, cuya clave privada se cifra con una clave derivada por HKDF-SHA256, como en el ADR-0014;
- esa clave sale de una firma de Hello sobre un reto aleatorio que se guarda junto a la copia;
- para renovar la copia basta la clave pública; para leerla se pide Hello.

Esto depende de que las firmas de Hello sean deterministas para el mismo reto (RSA PKCS#1 v1.5, como documenta `KeyCredential`), lo que **debe confirmar una prueba antes** del paso del escritorio. Si no se cumple, la parte del escritorio se para y se corrige este registro.

**Detalles del escritorio (2026-12-10):** el archivo de la llave va junto a la copia y guarda la clave pública en claro, el reto y la clave privada sellada con AES-256-GCM bajo `HKDF-SHA256(firma, reto, "KeyNexa codes key v1")`, con el alias y la clave pública en los datos asociados. Hello usa la credencial del desbloqueo rápido; el reto aleatorio propio y el texto `info` separan los dos usos. A diferencia de Android, una llave que falta o no se puede leer no se recrea sola, porque eso necesita Hello: los ajustes ofrecen volver a activar la opción. En el escritorio todavía no hay acceso directo. Los códigos descifrados se cierran al volver atrás, al minimizar la ventana, al bloquearse o suspenderse Windows, o tras el tiempo de inactividad de los ajustes. Otro proceso del mismo usuario de Windows podría cambiar la clave pública para que la siguiente renovación cifre con su propia llave; eso entra en T23, como leer la memoria del proceso.

**Resultado de la prueba (2026-12-10):** se cumple. En el PC del titular, con una credencial de prueba propia (`KeyNexa.QuickUnlock.Probe`), se firmó el mismo reto aleatorio en dos procesos distintos con el PIN: las dos firmas tenían 256 bytes y sus etiquetas SHA-256 coincidieron; la sonda solo mostró las etiquetas, nunca las firmas (`helloProbe --args="persistencia <archivo>"`). El 2026-10-19 dos firmas en un mismo proceso ya habían salido idénticas byte a byte (ADR-0014). Una llave de Hello nueva (PIN restablecido, Hello quitado y vuelto a configurar) firma distinto: la copia falla entonces su comprobación GCM y se trata como una copia ilegible, que se borra y se vuelve a escribir en el siguiente desbloqueo con la contraseña maestra, como en Android.

## Consecuencias

- El titular abre todos los códigos solo con la huella, mientras las contraseñas mantienen su regla.
- Hay una segunda copia de los secretos de doble factor en el dispositivo, fuera del `.kdbx`:
  - la protege una llave que nunca sale del hardware seguro y que pide una biometría fuerte en cada uso;
  - no entra en las copias de seguridad;
  - se borra al desactivar la opción o quitar la bóveda.

  La amenaza T31 recoge lo que queda.
- La copia puede ser más antigua que la bóveda: los códigos añadidos o quitados en otro sitio aparecen tras el siguiente desbloqueo en este dispositivo. La pantalla dice cuándo se escribió.
- Cambiar la contraseña maestra de la bóveda no afecta a la copia; registrar una huella nueva la borra hasta el siguiente desbloqueo con la contraseña.
- El código nuevo de `core/vault` (el lector de la copia, que maneja todos los secretos a la vez) tiene pruebas con entradas mal formadas, truncadas y demasiado grandes, y fuzzing. Toda la función pasa una revisión de seguridad antes de publicarse.
