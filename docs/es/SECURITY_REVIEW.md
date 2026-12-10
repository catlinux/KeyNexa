# Revisión de seguridad

[English](../SECURITY_REVIEW.md) | [Español](SECURITY_REVIEW.md)

Aquí se guardan cuatro revisiones. La primera es la revisión final antes de la 1.0 de Android (paso B3 de la hoja de ruta y la parte de código del paso Z), hecha el 2026-10-18 sobre la versión 0.33.3; los arreglos que provocó están en la 0.33.4 a la 0.33.11. La segunda, la [revisión del cliente de escritorio](#revisión-del-escritorio-2026-10-27), cubre lo que vino después, la tercera, la [revisión de los códigos de doble factor y de las actualizaciones](#revisión-de-los-códigos-de-doble-factor-y-de-las-actualizaciones-2026-12-09), lo que vino tras ella, y la cuarta, [revisión de la pantalla de códigos](#revisión-de-la-pantalla-de-códigos-2026-12-10), la copia de los códigos que se abre con la huella.

## Alcance y método

- **Código:** todos los módulos del repositorio: `core/vault`, `core/kdbx`, `core/sync`, `platform/android`, `platform/cloud`, `apps/android` (fuentes `main`, `offline` y `cloud`), el `third_party/kotpass` incluido (solo donde toca entradas no fiables y los cambios locales), y los flujos de CI y de publicación. Unas 15.000 líneas de código de KeyNexa y 10.000 de código incluido.
- **Cómo:** una lectura manual por riesgo (secretos en memoria y en disco, guardado seguro y recuperación, nube, superficie de Android, analizador incluido, cadena de suministro) y búsquedas automáticas en todo el código de registros, `http://`, aleatoriedad insegura, componentes exportados, archivos temporales o legibles por todos y contraseñas guardadas como `String`. Cada arreglo vino con una prueba, y con una prueba que fallaba antes del arreglo cuando se pudo.
- **Dispositivo:** un Pixel 10 Pro (Android 17) por adb con la bóveda ficticia `prova-nube`: desbloqueo con el teclado propio y con el del sistema, borrado al pasar a segundo plano, bloqueo en segundo plano, copia a la nube en Backblaze B2, recuperación de una copia sin guardar que había quedado perdida, texto grande. La conexión se cortó durante la revisión; las comprobaciones pendientes están más abajo.
- **Quién:** un modelo de IA (Claude Opus) trabajando para el titular. Es una revisión documentada, **no una auditoría externa independiente**; la hoja de ruta pide una de las dos antes de la 1.0, y se recomienda una segunda opinión independiente (otro modelo o una persona).

## Hallazgos corregidos

| # | Gravedad | Área | Hallazgo | Corregido en |
| --- | --- | --- | --- | --- |
| R1 | Media | Nube | Dos bóvedas con el mismo nombre compartían carpeta en la nube y número de «copias a conservar», así que las subidas de una podían borrar por rotación todas las copias de la otra. | 0.33.4 |
| R2 | Media (JVM), baja (Android) | Analizador incluido | El analizador XML incluido con kotpass resolvía entidades externas en la JVM (XXE). Un archivo de clave XML hostil podía meter un archivo local en la clave o conectarse a la red. `THREAT_MODEL` T11 ya decía que estaba desactivado; no lo estaba. El analizador de Android no las cargaba, pero los clientes de escritorio funcionarán en la JVM. | 0.33.7 |
| R3 | Media | Publicación | El trabajo de publicación ejecutaba la compilación (Gradle, plugins, dependencias, acciones de terceros fijadas por etiqueta) en la misma máquina donde luego decodificaba la clave de firma, y no comprobaba que el APK offline no pidiera permiso de Internet, un control que el plan daba por hecho. | 0.33.6 (lo comprueba la próxima etiqueta) |
| R4 | Baja a media | Sincronización | La cabecera sin cifrar de una copia de conflicto podía pedir una derivación de clave enorme dentro de los límites absolutos del motor; se descifraba en cada apertura en el hilo que también guarda. | 0.33.5 |
| R5 | Baja | Teclado | Con un lector de pantalla activo, el teclado de KeyNexa leería cada tecla en voz alta, mientras que el del sistema sigue el ajuste de Android de no leer las contraseñas. | 0.33.3 |
| R6 | Baja | Guardado | Un guardado que fallaba limpiamente dejaba su copia privada sin guardar sin ofrecer tras cerrar la app, y las copias de intentos fallidos nunca se borraban tras un guardado posterior correcto. | 0.31.0 |
| R7 | Baja | Entrada | *Abrir URL* se ofrecía para cualquier dirección pero solo se abren las http y https; un móvil sin navegador se cerraba al pulsarlo. | 0.33.8 |
| R8 | Baja | Accesibilidad | Los botones de altura fija cortaban su etiqueta con texto grande (*Desbloquear con biometría*). | 0.33.1 |
| R9 | Informativo | CI | El fallo intermitente del trabajo de keepass-rs era la verificación de dependencias de Gradle de un POM sin suma, no una diferencia de interoperabilidad. | 0.33.9 |

**Regresión causada por esta revisión:** la primera versión del arreglo de R2 (0.33.7) también ponía `isExpandEntityReferences = false`, lo que en Android rompe las entidades XML predefinidas que contiene toda bóveda, así que cualquier bóveda se leía como dañada. Las pruebas unitarias se ejecutan en la JVM y no lo detectaron; el móvil sí. Corregido en la 0.33.11, manteniendo la protección contra entidades externas.

Además, en los mismos días y antes de esta revisión: se ignoran los toques bajo ventanas de otras apps (0.30.5), la pantalla de desbloqueo menciona en voz baja un teclado o servicio de accesibilidad que no viene con el sistema (0.31.0), y las contraseñas maestras se escriben con el teclado de KeyNexa (0.32.0 a 0.33.0; [ADR-0010](decisions/0010-in-app-password-keypad.md)).

## Riesgos aceptados y puntos abiertos

| # | Gravedad | Punto | Decisión |
| --- | --- | --- | --- |
| A1 | Baja | La clave secreta de la nube se guarda como `String` mientras se usa, y las credenciales serializadas no se borran tras cifrarlas. | Aceptado: en disco están cifradas con una clave no exportable del Keystore; de todos modos, las cadenas de la JVM no se pueden borrar de forma fiable. |
| A2 | Baja | La comprobación de `<!DOCTYPE` en las respuestas S3 lee los bytes como Latin-1, así que un documento en UTF-16 la pasaría. | Aceptado: el servidor es el que configuró el usuario, por HTTPS, y el analizador de Android no carga entidades externas; el refuerzo del analizador sigue aplicándose. |
| A3 | Baja | El tamaño de una respuesta S3 no está limitado. | Aceptado: la misma confianza que en A2. |
| A4 | Informativo | Los nombres de los objetos en la nube muestran el nombre saneado de la bóveda (T20). | Documentado; el usuario puede elegir un nombre neutro. |
| A5 | Informativo | `ci.yml` y `fuzz.yml` usan acciones fijadas por etiqueta. | Aceptado por ahora: esos trabajos no tienen secretos. Fijarlas cuando se actualicen las herramientas. |
| A6 | Baja | `BiometricStore.save` no es atómico (de la revisión de la 0.10.2). | Aceptado: un blob roto acaba en la petición de contraseña y se borra. |
| A7 | Residual | Un servicio de accesibilidad o un sistema comprometido todavía pueden leer lo que se escribe o se muestra (T22). | Fuera del alcance de una app; mitigado con el aviso discreto, la opción de archivo de clave y la 2FA. |

## Comprobaciones en el móvil

Hechas el 2026-10-18 al volver la conexión (versión 0.33.11):

- **Matar la app durante un guardado:** 13 cierres forzados entre 0,4 y 4,4 segundos después de *Guardar*. Antes de la escritura se pierde la edición en curso y el archivo no se toca; después, la edición queda guardada. El archivo nunca quedó dañado. La escritura en sí dura pocos milisegundos y no se pudo acertar desde adb; la recuperación tras una escritura cortada sigue cubierta por las pruebas de inyección de fallos (AC3).
- **Una variante sobre la otra:** la `offline` instalada sobre la `cloud` conserva bóvedas y ajustes y no muestra la opción de nube; la `cloud` instalada de nuevo conserva la configuración de la nube, y una copia se sube a Backblaze B2 con la carpeta nueva de R1.
- **Borrar el historial de una entrada:** de 10 versiones anteriores a 0, y siguen en 0 tras bloquear y volver a abrir.
- **Lector de pantalla:** con TalkBack activo, la pantalla de desbloqueo ofrece el teclado del sistema y no el teclado propio. TalkBack se desactivó de nuevo y se restauraron los ajustes de accesibilidad.

- **El diálogo de «otra contraseña» de una copia de conflicto:** una copia de `prova-nube` recifrada con otra contraseña y con una entrada más (hecha con `keepassxc-cli`). El diálogo se abre con el teclado de KeyNexa y sin el del sistema; una contraseña incorrecta se rechaza con un mensaje claro; la correcta fusiona la copia (aparece la entrada nueva y la bóveda se guarda), y *Borrar las copias* elimina el archivo.

Aplazado por el titular, sin bloquear la 1.0: desbloqueo biométrico en un móvil sin StrongBox y con API 26–29, y Argon2 en un móvil modesto.

## Revisión del escritorio (2026-10-27)

Hecha sobre la versión 1.11.2; los arreglos están en la 1.11.2 y la 1.11.3.

- **Alcance:** todo lo añadido desde la 0.33.11, unas 15.300 líneas de Kotlin de producción: `platform/windows` (DPAPI, portapapeles, protección de capturas, eventos de sesión y de energía, Windows Hello sobre WinRT), `platform/desktop` (almacenamiento de archivos, ajustes, temporizador del portapapeles, almacenes de la nube, la política del desbloqueo rápido), los almacenes de `platform/jvm`, la sincronización por la nube en `core/sync`, `core/session` y `platform/cloud`, el cableado del desbloqueo, el portapapeles y el desbloqueo rápido en `apps/desktop`, las sugerencias de usuario y el trabajo `windows` del flujo de publicación.
- **Cómo:** el mismo método que arriba. Las pantallas que nunca tocan un secreto solo se miraron por encima, no línea a línea.
- **Quién:** el mismo modelo de IA (Claude Opus) para el titular; de nuevo, **no es una revisión independiente**.

### Hallazgos corregidos

| # | Gravedad | Área | Hallazgo | Corregido en |
| --- | --- | --- | --- | --- |
| R10 | Media | Windows Hello | Mientras esperaba el PIN, el código que trae el prompt de Hello al frente se ejecutaba cada 150 ms durante hasta cinco minutos, con una pulsación de Alt simulada cada vez. Un usuario que cambiaba a otra ventana volvía arrastrado, y lo que escribiera para esa ventana podía llegar al campo del PIN, donde los intentos fallidos cuentan para el bloqueo de Hello. Ahora para en cuanto el prompt queda delante, o a los cinco segundos. | 1.11.2 |
| R11 | Baja a media | Sincronización | Una copia bajada de la nube se descifraba sin el límite de coste de la derivación de clave que R4 puso a las copias de conflicto, así que quien pudiera escribir en el bucket podía tener ocupado mucho tiempo el hilo que también guarda. Los dos caminos comparten ahora un mismo límite, con una prueba que falla sin él. | 1.11.3 |

### Riesgos aceptados y puntos abiertos

| # | Gravedad | Punto | Decisión |
| --- | --- | --- | --- |
| A8 | Baja a media | En el escritorio el teclado del sistema es el predeterminado, y con él la contraseña maestra vive en `String` de Compose, uno por pulsación, que no se pueden borrar y siguen en memoria hasta que el recolector la reutiliza. Lo mismo pasa con la contraseña del diálogo de las copias de conflicto. Un volcado del proceso, un volcado por fallo, el archivo de paginación o el de hibernación pueden contenerlas. El ADR-0014 decía que un volcado del proceso bloqueado solo contenía texto cifrado; eso vale para lo que guarda el desbloqueo rápido, no para estos restos, y el ADR ya lo dice. | Aceptado por ahora (las cadenas de la JVM no se pueden borrar de forma fiable, y en Android el teclado propio es el predeterminado). Pendiente en la [lista de pendientes](TODO.md): un campo de contraseña maestra borrable en el escritorio. |
| A9 | Informativo | La carpeta de instalación por usuario se puede escribir con ese usuario, así que un código que se ejecute como él podría sustituir los archivos del programa. | Igual que T23: una sesión comprometida queda fuera del alcance. |
| A10 | Baja | El MSI y el ZIP no están firmados, y su SHA-256 sale de la misma publicación, así que demuestra la descarga, no quién lo compiló. | Abierto: decisión D9 y el ADR de las actualizaciones automáticas. |
| A11 | Informativo | El trabajo `windows` de la publicación instala WiX desde Chocolatey, sin versión fija, cuando la máquina no lo trae. | Aceptado: ese trabajo no tiene secretos y los archivos se compilan desde el código de la etiqueta; fijarlo si la máquina deja de traer WiX. |
| A12 | Informativo | Mientras trae el prompt de Hello al frente, KeyNexa permite a cualquier proceso tomar el primer plano (`ASFW_ANY`) y envía una pulsación de Alt simulada. | Aceptado: solo dura hasta que el prompt queda delante (cinco segundos como mucho) y solo cambia el foco. |

### Comprobado sin hallazgos

- **Datos en reposo:** al archivo de la bóveda, a las copias privadas y a la nube solo llegan bytes KDBX cifrados; las escrituras van a un archivo temporal en la misma carpeta, forzado a disco y movido a su sitio; la carpeta de datos es `%LOCALAPPDATA%\KeyNexa`, que solo puede leer el usuario. El diario de guardado guarda huellas y referencias, nunca contenido.
- **Credenciales de la nube:** selladas con DPAPI para el usuario actual, con entropía propia de KeyNexa y un byte de versión; un blob dañado se abre como nada.
- **Portapapeles:** las marcas que dejan un secreto fuera del historial y del portapapeles en la nube se ponen antes del texto; el borrado solo vacía el portapapeles si aún tiene la copia de KeyNexa; bloquear y salir lo vacían al momento; el array copiado se borra.
- **Bloqueo:** Win+L y la suspensión llegan a la app por una ventana oculta en su propio hilo; una devolución de llamada que falla no detiene la vigilancia.
- **Red:** solo HTTPS (HTTP sin cifrar solo en las pruebas), nunca se siguen redirecciones, el analizador XML de las respuestas S3 rechaza DTD y entidades externas, y los errores de sincronización se guardan como tipos cerrados, nunca como mensajes.
- **Desbloqueo rápido:** HKDF-SHA256 sobre el HMAC de la JCA, comprobado con el RFC 5869; AES-256-GCM con la ubicación de la bóveda y la hora de activación como datos asociados; firma, clave y texto en claro borrados en todos los caminos; nada en los registros; un error de Hello, un descifrado fallido, otra bóveda, el límite de tiempo o unas credenciales cambiadas lo desactivan.
- **Registros:** la única salida es el manejador de excepciones no capturadas, que imprime la clase de la excepción y su pila, nunca su mensaje.
- **Publicación:** acciones fijadas por commit, el trabajo `windows` no tiene secretos, y el MSI se instala y se desinstala en la máquina antes de publicarse.

### Pendiente de comprobar a mano

El bloqueo con Win+L y al suspender, el desbloqueo rápido en un equipo sin Windows Hello (la opción debe quedar oculta) y un MSI instalado sobre otro anterior.

## Revisión de los códigos de doble factor y de las actualizaciones (2026-12-09)

Hecha sobre la versión 1.20.0; los arreglos están en la 1.20.1. Cierra la parte de seguridad del paso 7 del plan de doble factor y del paso 5 del plan de actualizaciones automáticas.

- **Alcance:** el código de doble factor de la 1.17.0 a la 1.20.0 (`Totp`, `TotpEdit`, `AuthenticatorMigration`, `AuthenticatorImport` y `AuthenticatorMatch` en `core/vault`; `core/qr`; las secciones de código de los dos editores, el escáner de cámara y las dos pantallas de importación) y las actualizaciones automáticas de la 1.12.0 a la 1.14.0 (`core/update`, `platform/update`, la instalación en Windows, el instalador de Android `cloud` y el trabajo de publicación del flujo de publicación).
- **Cómo:** el mismo método de arriba, siguiendo el camino del secreto desde donde entra (pegar, escribir, imagen, cámara, exportación) hasta la bóveda, y el de la actualización desde el canal hasta el instalador.
- **Quién:** el mismo modelo de IA (Claude Opus) para el titular; tampoco es **una revisión independiente**.

### Hallazgos corregidos

| # | Gravedad | Área | Hallazgo | Corregido en |
| --- | --- | --- | --- | --- |
| R12 | Media | Importación (escritorio) | El diálogo de importación se cerraba aunque la bóveda rechazara el guardado porque había otro en marcha: las elecciones se perdían sin aviso, y el usuario podía borrar después los códigos de Google Authenticator creyéndolos a salvo. Ahora se queda abierto, como el editor de entradas. | 1.20.1 |
| R13 | Baja | Imagen (escritorio) | *Abrir imagen…* decodificaba toda la imagen antes de mirar su tamaño, así que un archivo pequeño que declara una imagen enorme podía agotar la memoria y cerrar la app. Ahora el tamaño se lee primero de la cabecera, con una prueba. | 1.20.1 |
| R14 | Baja | Cámara (Android) | La vista del escáner usaba un `SurfaceView`, una capa aparte que las versiones antiguas de Android no siempre cubren con `FLAG_SECURE`, así que una captura de pantalla podía mostrar el código QR, que es el secreto. Ahora usa un `TextureView`, dibujado dentro de la ventana protegida. | 1.20.1 |
| R15 | Baja | Lector de la exportación | La exportación decodificada, que lleva todos los secretos en claro, y los secretos de las cuentas omitidas o de un lote rechazado se quedaban en memoria sin ponerse a cero. Ahora se ponen a cero; el texto del enlace en sí no se puede (A13). | 1.20.1 |
| R16 | Baja | Salir del escritorio | El hilo de la bóveda es de tipo daemon, así que cerrar la ventana, o el reinicio que instala una actualización, justo después de un cambio podía acabar el proceso antes de que empezara el guardado de ese cambio, y el cambio se perdía (un guardado ya en marcha lo recupera el guardado seguro). Ahora, al salir, se espera hasta 30 segundos al trabajo en cola. | 1.20.1 |

### Riesgos aceptados y puntos abiertos

| # | Gravedad | Punto | Decisión |
| --- | --- | --- | --- |
| A13 | Baja | Un secreto de doble factor pasa por texto que la JVM no puede borrar: el enlace pegado, el texto de un código QR, el campo Base32 y el campo `otp` de la entrada, como cualquier valor de campo. | Aceptado, por los motivos y con los límites de A8 y T3. |
| A14 | Info | Un enlace `otpauth` pegado puede quedarse en el historial del portapapeles (Win+V en Windows, el historial de algunos teclados de Android): KeyNexa vacía el portapapeles actual, pero no llega al historial. | Aceptado: escanear o abrir una imagen evita el portapapeles. |
| A15 | Media | La clave de actualizaciones (`UPDATE_SIGNING_KEY`) y el almacén de la clave de firma del APK son secretos del repositorio en GitHub Actions. Quien se haga con la cuenta de GitHub, o con cualquier token que pueda cambiar los flujos, puede subir un tag con un flujo de publicación modificado y firmar lo que quiera con los dos. El ADR-0015 decía que una cuenta robada no bastaba para hacer llegar una actualización; era demasiado: la clave de actualizaciones protege frente a un archivo de la publicación sustituido, una descarga manipulada y una red hostil, no frente a la cuenta. | **Aceptado por el titular el 2026-12-09 (opción a):** la cuenta de GitHub es el ancla de confianza y se protege como tal: un segundo factor físico, ningún token con el permiso `workflow`, y las claves SSH que pueden subir al repositorio solo en los equipos del titular. El ADR-0015 está corregido (1.20.1). Firmar el manifiesto a mano en el ordenador del titular, sin que la clave esté nunca en GitHub, queda como el paso siguiente si las publicaciones se vuelven frecuentes o la amenaza crece. |
| A16 | Info | Un manifiesto no caduca, así que quien controle el canal de actualizaciones puede seguir sirviendo el último firmado y dejar a los usuarios en una versión vieja sin que se note; lo más antiguo se rechaza. | Aceptado: la página de publicaciones sigue mostrando las versiones nuevas. |
| A17 | Info | Una descarga tiene un límite de tiempo para cada lectura, pero no uno total, así que un servidor lento puede alargarla; su tamaño está acotado. | Aceptado. |

### Comprobado sin hallazgos

- **Núcleo del doble factor:** vectores del RFC 6238; el `toString` de cada resultado oculta secretos, cuentas y códigos; la lectura nunca lanza excepciones; guardar deja un solo campo `otp` protegido y quita los otros formatos; los códigos y el historial siguen el guardado normal.
- **Lector de la exportación:** un lector de protobuf estricto, escrito a mano, con límites para el enlace, los datos decodificados, las cuentas, los secretos y los nombres; un mensaje anidado no puede leer fuera de su campo; se comprueban los varints, los números de campo y los tipos de cable; pruebas de fuzz y de truncado.
- **Imágenes y cámara:** el tamaño se comprueba antes de reservar los píxeles (Android reduce una imagen grande al decodificarla); los píxeles y los fotogramas de la cámara se ponen a cero tras usarlos y nada llega al disco; `CAMERA` se pide solo al pulsar *Escanear*, y el escáner se para con el primer código válido; la compilación `offline` sigue sin `INTERNET`.
- **Importación:** no se escribe nada hasta que el usuario confirma, todo va en un solo guardado, un código distinto ya existente pide confirmación, y los secretos se ponen a cero al cerrar la pantalla; el guardado aplica el cambio en el acto, así que ponerlos a cero no puede alcanzar una escritura pendiente.
- **Portapapeles y registros:** un enlace pegado se borra si sigue ahí; nada de este código escribe registros.
- **Actualizaciones:** la firma se comprueba antes de leer el manifiesto; un lector de manifiestos estricto; solo se ofrecen versiones más nuevas, y se rechaza lo que sea más antiguo que la versión más alta vista; solo HTTPS, con cada redirección comprobada contra los servidores de GitHub; límites de tamaño; el SHA-256 se comprueba tras la descarga y otra vez antes de instalar; `msiexec` desde la carpeta del sistema, sin consola; en Android el receptor del resultado no se exporta, el intent pendiente es explícito, y se comparan el nombre del paquete, la versión y los certificados de firma antes del instalador del sistema, que los vuelve a comprobar; la clave pública del flujo coincide con la de la app; el archivo de la clave se borra al final del trabajo, también si falla.

### Pendiente de comprobar a mano

- Códigos de doble factor en el móvil: el editor de Android (1.19.0), la importación (1.20.0), un código QR denso y una captura de pantalla con el escáner abierto, que debe salir negra.
- Actualizaciones de punta a punta: una versión instalada que ofrece e instala la siguiente en Windows y en Android, incluida una instalación con un guardado en cola.

## Revisión de la pantalla de códigos (2026-12-10)

Hecha sobre la versión 1.22.0; los arreglos están en la 1.22.1. Cierra el paso 6 del plan de la pantalla de códigos ([ADR-0017](decisions/0017-codes-screen.md)) y la parte de Android de T31.

- **Alcance:** la copia y la pantalla de los códigos de la 1.20.4 a la 1.22.0: `CodesSnapshot` en `core/vault`; `CodesCrypto`, `CodesKeys`, `CodesStore` y `CodesCopy` en `apps/android/.../security`; `CodesScreen` y `LockedCodes` en `ui/codes`; el interruptor *Códigos con huella*, el botón *Códigos*, el acceso directo y su intent en `MainActivity`.
- **Cómo:** el mismo método de arriba, siguiendo el secreto desde la bóveda abierta hasta el archivo cifrado y desde el archivo, tras la huella, hasta la pantalla y el portapapeles; se leyó cada camino de fallo del Keystore y de los archivos para ver qué deja en disco y en memoria.
- **Quién:** el mismo modelo de IA (Claude Opus) para el titular; de nuevo, **no es una revisión independiente**.

### Hallazgos corregidos

| # | Gravedad | Área | Hallazgo | Corregido en |
| --- | --- | --- | --- | --- |
| R17 | Baja | Copia de los códigos | La copia se escribe en un ámbito de corrutinas sin manejador de excepciones. Un fallo no declarado del Keystore, de los archivos o del servicio de accesos directos del lanzador cerraría el proceso, y otra vez en cada desbloqueo, que renueva la copia. Ahora ese fallo se publica como *llave no disponible* y la cola sigue, con una prueba. | 1.22.1 |
| R18 | Baja | Pantalla de códigos | Al abrir los códigos solo se capturaba `GeneralSecurityException` al preparar la llave, así que una `ProviderException` de un Keystore que falla cerraba la app en cada pulsación de *Códigos*. Ahora se trata como una llave inutilizable. | 1.22.1 |

### Riesgos aceptados y puntos abiertos

| # | Gravedad | Punto | Decisión |
| --- | --- | --- | --- |
| A18 | Baja | La llave pública cifra sin pedir nada, así que un código que pueda escribir en la carpeta privada de la app podría cambiar la copia por una falsa o más antigua; aun así no puede leerla. | **Aceptado por el titular el 2026-12-10**: escribir ahí supone que el aislamiento de la app ya está roto (T22). |
| A19 | Info | La acción del acceso directo llega a la actividad principal exportada, como el propio intent del lanzador, así que otra app puede llevar KeyNexa a la petición de huella de los códigos; eso acaba una edición en curso que no se había guardado. No averigua nada y la huella se sigue pidiendo. | **Aceptado por el titular el 2026-12-10**. |
| A20 | Info | Con *Permitir capturas* activado (desactivado por defecto), la miniatura de recientes puede mostrar la pantalla de códigos, como cualquier pantalla de la bóveda. | **Aceptado por el titular el 2026-12-10**: es decisión del titular. |
| A21 | Info | Una entrada cuyo título, usuario o cuenta supera lo que admite la copia (512 caracteres), o cuyo secreto no está entre 1 y 128 bytes, se queda fuera de la copia sin aviso. | **Aceptado por el titular el 2026-12-10**: su código se sigue viendo en la bóveda abierta; el aviso puede llegar más adelante. |

### Comprobado sin hallazgos

- **Llave:** RSA-2048 en el Keystore de Android, solo para descifrar, `BIOMETRIC_STRONG` en cada uso (sin PIN ni patrón en su lugar), invalidada al registrar huellas, utilizable solo con el dispositivo desbloqueado y en StrongBox si lo hay. La petición lleva un `CryptoObject`, así que es la propia llave la que comprueba la huella, no una respuesta con la que se pudiera engañar a la app.
- **Sobre y formato:** llave AES-256 e IV nuevos en cada escritura, datos asociados ligados al alias de la bóveda, un lector estricto de longitudes fijas que rechaza entero un archivo dañado, y la llave de datos y el texto en claro puestos a cero; el formato de la copia es el del paso 3, estricto, acotado y probado con fuzzing.
- **Almacenamiento:** `noBackupFilesDir` (fuera de la copia de seguridad y de la transferencia entre dispositivos), renombrado atómico, nombres de archivo a partir de un hash de la ubicación, nada en claro en disco.
- **Ciclo de vida:** desactivar la opción o quitar la bóveda borra la llave, la copia y la marca; una llave invalidada o una copia ilegible borran la copia y la llave y mantienen la opción; las escrituras se hacen en el orden en que se piden; la copia sigue a la bóveda abierta por identidad.
- **Pantalla:** solo códigos, nunca secretos ni contraseñas; un código copiado es un recorte sensible con el temporizador del portapapeles; la copia descifrada se pone a cero al salir de la pantalla y cuando la app se detiene, lo que además cancela una petición pendiente; la bóveda que ya está abierta muestra sus códigos en vivo.
- **Acceso directo:** dinámico, solo existe mientras hay una copia, y su intent no lleva bóveda, ubicación ni código; una actividad recreada no lo repite.
- **Registro:** nada de este código escribe en el registro.

### Comprobado en el móvil

Por adb con una bóveda ficticia, el 2026-12-10: los códigos coinciden con los del escritorio; el archivo cifrado (522 bytes) no contiene nada en claro; con la bóveda bloqueada, la huella abre los códigos y se ve la fecha de la copia; *Cancelar* vuelve al inicio; pasar a segundo plano cierra los códigos; el acceso directo solo existe con copia y pide la huella. Ese día también se hicieron las comprobaciones a mano de los códigos de doble factor de la revisión anterior (editor, importación, QR denso, captura negra con el escáner abierto).

### Pendiente de comprobar a mano

- Registrar una huella nueva: la copia se debe rechazar con su mensaje y volver a escribirse en el siguiente desbloqueo con la contraseña maestra.
- La elección de bóveda, con dos bóvedas que guarden copia.
- Las actualizaciones de punta a punta, como en la revisión anterior.

### Parte del escritorio (2026-12-10)

Hecha sobre la versión 1.24.0, tras los pasos de escritorio del plan (1.22.2 a 1.24.0): el traslado de la copia a `platform/jvm`, `DesktopCodesKeys` en `platform/desktop`, y el interruptor, la pantalla de códigos y el flujo con la bóveda cerrada en `apps/desktop`. Antes, una prueba confirmó que la firma de Windows Hello de un mismo reto es igual en procesos distintos (ADR-0017). Ningún hallazgo necesitó arreglo.

| # | Gravedad | Punto | Decisión |
| --- | --- | --- | --- |
| A22 | Baja | La clave pública de `<alias>.key` está en claro y la renovación la usa sin Hello, así que otro proceso del mismo usuario de Windows podría cambiarla y la siguiente renovación cifraría los códigos con su propia llave. | **Pendiente de la decisión del titular** (propuesta: aceptar). Un proceso así ya puede leer la memoria y los datos privados de KeyNexa (T23); los datos asociados siguen impidiendo que una pública cambiada abra la privada real. |
| A23 | Info | Tras Hello, la clave privada es un objeto de la JCA y el cifrador que descifra la guarda hasta que el recolector de basura la libera; ninguno de los dos se puede poner a cero. | **Pendiente de la decisión del titular** (propuesta: aceptar), como A8 y A13: los bytes PKCS#8, la firma y la llave derivada se ponen a cero, y el cifrador se usa una sola vez. |
| A24 | Info | La comprobación de inactividad de la pantalla de códigos con la bóveda cerrada se hace cada 15 segundos, así que la pantalla puede seguir hasta 15 segundos después del tiempo de inactividad. | **Pendiente de la decisión del titular** (propuesta: aceptar). |
| A25 | Info | Los códigos y el desbloqueo rápido comparten la credencial de Windows Hello. Restablecer o quitar Windows Hello deja ilegible la copia de los códigos: se borra en el siguiente intento y vuelve al activar de nuevo la opción. | **Pendiente de la decisión del titular** (propuesta: aceptar): es el equivalente en el escritorio de la invalidación por huellas de Android. |

**Comprobado sin hallazgos:** el archivo de la llave tiene un lector estricto (versión, longitudes, tamaño total, una pública X.509 válida) y se sustituye de forma atómica; la privada se sella con AES-256-GCM bajo HKDF-SHA256 de la firma de Hello, con el alias y la pública en los datos asociados; cancelar o un fallo de Hello no borran nada, y solo una llave o copia ilegible se invalida; la credencial de Hello solo se crea si falta y nunca se borra ni se reemplaza (`FailIfExists`), así que desactivar el desbloqueo rápido no estropea los códigos; los códigos descifrados se ponen a cero al salir de la pantalla, al minimizar la ventana, al bloquearse o suspenderse Windows (digan lo que digan los ajustes de la bóveda) y tras el tiempo de inactividad; un código copiado pasa por el portapapeles sensible; el interruptor solo aparece con Hello y una bóveda abierta; nada escribe en el registro.

**Pendiente de comprobar a mano (escritorio, con el PIN del titular):** activar la opción pide Hello y deja `<alias>.key` y `<alias>.codes` en `%LOCALAPPDATA%\KeyNexa\codes` sin nada en claro; el botón *Códigos* del inicio abre los códigos con Hello y coinciden con los del móvil; cancelar vuelve; minimizar los cierra; desactivar la opción borra la llave y la copia.

## Veredicto

No queda abierto ningún hallazgo de gravedad alta en ninguna de las cuatro revisiones. La 1.0 de Android salió tras la primera. El titular aceptó el punto A15 (opción a). Para que el escritorio deje de ser una versión preliminar: las comprobaciones a mano de arriba, la decisión D9, lo que queda de A8 y la revisión independiente que pide la hoja de ruta (otro modelo o una persona), que ninguna de estas revisiones es.
