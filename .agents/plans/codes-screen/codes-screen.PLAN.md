# Pantalla de códigos con huella y correcciones de la prueba en el móvil (2026-12-10)

Implementa el [ADR-0017](../../../docs/decisions/0017-codes-screen.md) (aceptado); **manda el ADR**. Antes van las correcciones que salieron de la prueba en el móvil del 2026-12-10. Cada paso: archivos, criterio de terminado, ejecutor, versión. El ejecutor marca `[x]` con fecha y versión y, ante un imprevisto de diseño, **para y lo anota aquí**.

Punto de partida: `VERSION` 1.20.1 en local, sin publicar (12 commits por delante de `origin`). En `CHANGELOG.md` ya hay una entrada en `[Unreleased]` / `[Sin publicar]` con el ADR-0017: el primer paso que suba la versión la mueve a su sección.

Reglas fijas (AGENTS.md):
- Docs bilingües en el mismo commit (`bash scripts/check-docs-i18n.sh`); `VERSION` + CHANGELOG en/es en cada paso.
- Validar con `.\gradlew.bat check`.
- Sin push ni tag sin permiso.
- **Nunca** registrar, escribir en temporales en claro ni poner en `toString` un secreto, un URI `otpauth` o un código; los mensajes de error no llevan valores.
- Pruebas solo con secretos ficticios; nunca las bóvedas reales del titular (`Claus.kdbx`, `KeyNexa.kdbx`); sin TalkBack.
- AgentRelay: JSON de la tarea en `%TEMP%`, árbol limpio, revisar SIEMPRE el diff.

Prueba en el móvil (Pixel 10 Pro, Android 17, depuración inalámbrica; el titular da la dirección `ip:puerto`):
- `.\gradlew.bat :apps:android:installOfflineDebug` (la app `.debug` instalada es la `offline`).
- Bóveda `testdata/kpxc-argon2d-tags-totp.kdbx` (contraseña `test-password-1`) en `/sdcard/KeyNexaPruebaTOTP/`. Android no deja elegir `Download` como carpeta.
- Ayudantes de la sesión del 2026-12-10, a rehacer si se borró el scratchpad: `uiautomator dump` + listado de textos y centros; `screencap`; teclear la contraseña con el teclado propio de KeyNexa (la capa `?123` tiene `ABC` abajo a la izquierda, en otra fila que la de letras). En Git Bash hay que poner `MSYS_NO_PATHCONV=1` para las rutas `/sdcard`.

## Pasos

- [x] **1. Atrás dentro de la bóveda, foco y fecha relativa (Android)** (hecho 2026-12-10, 1.20.2; probado en el móvil por adb: Atrás en detalle, editor y raíz; foco tras Usar, Cancelar y Quitar; fecha relativa) · `apps/android/.../AppRoot.kt`, `OpenVaultScreens.kt`, `ui/edit/EntryEditScreen.kt`, `ui/edit/TotpSection.kt`, `ui/entry/EntryDetailScreen.kt`, `ui/group/GroupScreen.kt`, `res/values{,-es}/strings.xml`.
  - Hoy el `BackHandler` de `AppRoot.kt` (línea ~389) bloquea la bóveda y vuelve a Inicio ante cualquier Atrás del sistema que no sea en Inicio o Ajustes, también desde el detalle, un grupo o el editor. En el editor se pierde lo no guardado sin preguntar.
  - Nuevo comportamiento:
    - el Atrás del sistema hace lo mismo que la flecha «Volver» de cada pantalla;
    - solo en el grupo raíz de la bóveda (y en Desbloquear) sigue bloqueando, limpiando el portapapeles y volviendo a Inicio, como hoy;
    - en el editor pasa por `requestCancel` (el diálogo «¿Descartar los cambios?» si hay cambios). El editor registra su propio `BackHandler`, compuesto después del de `AppRoot`, para que tenga prioridad;
    - con un diálogo abierto, Atrás solo cierra el diálogo;
    - en Buscar, Papelera e Importar, Atrás vuelve a la pantalla anterior.
  - Foco: al cerrar los diálogos de `TotpSection` («Escribir el secreto», «Pegar enlace», confirmaciones), el foco no debe saltar a otro campo ni abrir el teclado. Usar `LocalFocusManager.clearFocus()` al cerrar.
  - Fecha relativa: «Modificada Hace 0 minutos» → con menos de un minuto, `entry_detail_modified_now` («Modificada ahora mismo» / «Modified just now»); si no, el texto relativo con la primera letra en minúscula según el idioma («Modificada hace 3 días»). Lo mismo en `GroupScreen.kt` si usa el mismo patrón.
  - Pruebas unitarias donde sea posible (la regla de Atrás como función pura que, dada la pantalla actual, dice «volver» o «bloquear», con su test).
  **Terminado cuando** pasa `.\gradlew.bat check` y, en el móvil: Atrás desde el detalle vuelve al grupo; desde el editor con cambios pregunta; desde la raíz bloquea. Ejecutor: **AgentRelay, esfuerzo medio**; la prueba en el móvil la hace el orquestador por adb. Versión **1.20.2** (parche). CHANGELOG en/es, en «Fixed»/«Corregido».

- [x] **2. Desplegables accesibles y aviso al importar** (hecho 2026-12-10, 1.20.3; probado en el móvil por adb: los desplegables dan su etiqueta en `content-desc` y el aviso «Códigos importados: 2» sale tras importar; `uiautomator` no muestra `stateDescription`) · `ui/shared/.../fields/ChoiceField.kt` y sus 9 llamadas (Android y escritorio: `EntryEditScreen.kt`, `TotpSection.kt`, `AuthenticatorImportScreen.kt`, `DesktopAuthenticatorImport.kt`, `DesktopEntryEditPanel.kt`, `DesktopTotpSection.kt`), `OpenVaultScreens.kt` (Android, tras `applyAuthenticatorImport`), el equivalente del escritorio, y las cadenas en/es de los dos.
  - `ChoiceField`: hoy la capa pulsable que tapa el campo es un `Spinner` sin texto, y un lector de pantalla no lee la etiqueta ni el valor. Pasar `label` a `String`. La capa lleva `semantics { contentDescription = label; stateDescription = valor visible }` con `Role.DropdownList`, y el `OutlinedTextField` de debajo se oculta a la accesibilidad (`clearAndSetSemantics {}`) para no tener dos paradas.
  - Importar: después de guardar, avisar «Códigos importados: N» (N = cuentas aplicadas, sin contar las omitidas ni las no admitidas), con el mecanismo de avisos que ya usa la app (no añadir bibliotecas). En el escritorio, igual.
  **Terminado cuando** pasa `check` y, en el móvil, `uiautomator dump` muestra la etiqueta y el valor en el nodo del desplegable. Sin TalkBack. Ejecutor: **AgentRelay, esfuerzo medio**. Versión **1.20.3** (parche).

- [x] **3. Formato de la copia de códigos en el núcleo** (hecho 2026-12-10, 1.20.4; revisado por el orquestador con Opus: lectura acotada, puesta a cero al fallar, secretos sin compartir con la bóveda, mismos rangos que el lector de TOTP; el llamador debe poner a cero los bytes en claro que pasa a `decode` y los que devuelve `encode`) · `core/vault/.../CodesSnapshot.kt` (nuevo) y `CodesSnapshotTest.kt`.
  - `CodesSnapshot(writtenAt: Instant, items: List<CodeItem>)` y `CodeItem(entryId: UUID, title: String, userName: String, account: String?, config: TotpConfig)`. Su `toString` no muestra secretos.
  - `Vault.codesSnapshot(now): CodesSnapshot`: las entradas con `totp()` legible, fuera de la papelera, ordenadas por título.
  - `encode(): ByteArray` y `CodesSnapshot.decode(bytes): CodesSnapshot?`. Formato:
    - byte de versión `1`;
    - `writtenAt` en milisegundos (int64);
    - número de elementos;
    - por elemento: UUID de 16 bytes; textos en UTF-8 con su longitud (varint o int32, a elegir, documentado); algoritmo como byte; dígitos; periodo; secreto con su longitud.
  - Límites, aplicados también al escribir: ≤ 1000 elementos, secreto de 1 a 128 bytes, textos ≤ 512 caracteres en UTF-8 válido. Si sobra un byte, falta uno o algo no cuadra, el resultado es `null`, sin excepciones.
  - `wipe()` pone a cero los secretos. `encode` no guarda copias intermedias de los secretos sin ponerlas a cero.
  - Pruebas: ida y vuelta con los tres algoritmos y 6/8 dígitos; truncado en cada byte; longitudes enormes; versión desconocida; UTF-8 inválido; más de 1000; y un fuzz de entradas aleatorias que solo puede dar `null` o un resultado válido (seguir el estilo del fuzz de `AuthenticatorMigrationTest`).
  **Terminado cuando** pasa `.\gradlew.bat :core:vault:check`. Ejecutor: **AgentRelay, esfuerzo alto**; **revisión del orquestador con Opus**, porque maneja todos los secretos. Versión **1.20.4** (parche, interno).

- [x] **4. Almacén cifrado de la copia (Android)** (hecho 2026-12-10, 1.20.5; revisado por el orquestador con Opus: corregidos el orden de las escrituras (dispatcher serie) y las excepciones del Keystore al abrir; falta comprobar en el móvil, en el paso 5, que el Keystore acepta OAEP SHA-256 con MGF1-SHA-1 al cifrar con la pública y al descifrar) · `apps/android/.../security/CodesKeys.kt` y `CodesStore.kt` (nuevos), sus pruebas, el enganche en `AppContainer.kt`/`AppRoot.kt` y `AppSettings.kt` (ajuste por bóveda).
  - Seguir al pie de la letra la sección «Cómo se cifra (Android)» y «Cuándo se escribe y se borra» del ADR-0017:
    - RSA-2048 en el Keystore con alias `keynexa.codes.<hash>`: autenticación en cada uso, `BIOMETRIC_STRONG`, invalidación al registrar huellas, `setUnlockedDeviceRequired`, StrongBox con caída al TEE (copiar el patrón de `BiometricKeys`);
    - OAEP con SHA-256 y MGF1-SHA-1. La clave pública cifra en software: `Cipher.getInstance("RSA/ECB/OAEPPadding")` con `OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)`, y el mismo `OAEPParameterSpec` al descifrar con la privada;
    - AES-256-GCM con clave e IV nuevos en cada escritura y AAD `KeyNexa codes v1` + alias;
    - archivo `noBackupFilesDir/codes/<alias>.codes` con versión, clave envuelta, IV y texto cifrado, escrito en un archivo del mismo directorio y renombrado.
  - Separar la criptografía (Keystore) del formato del archivo y de la política (cuándo escribir y cuándo borrar), para probar la política con una llave falsa en pruebas JVM.
  - Escribir la copia, si la opción está activa para esa bóveda:
    - al pasar a `SessionState.Open`;
    - cuando cambia el contenido abierto (guardado o recarga);
    - siempre fuera del hilo principal.
  - Borrar archivo y llave al desactivar la opción, al quitar la bóveda de la lista, si la llave da `KeyPermanentlyInvalidatedException` o si la copia no se descifra o no se lee.
  - **Sin interfaz todavía**, salvo lo imprescindible para probar (nada visible al usuario).
  **Terminado cuando** pasa `check` y las pruebas de la política. Ejecutor: **AgentRelay, esfuerzo alto**; revisión del orquestador con Opus. Versión **1.20.5** (parche, interno).

- [x] **5. Pantalla «Códigos» (Android)** 5a hecho 2026-12-10, 1.21.0 (pantalla dentro de la bóveda, interruptor y PRIVACY; probado en el móvil por adb: códigos iguales a los del PC, archivo cifrado de 522 bytes con clave envuelta de 256 sin texto en claro, así que el Keystore acepta cifrar con la pública); 5b hecho 2026-12-10, 1.22.0 (sin bóveda con huella, botón, acceso directo dinámico en lugar del estático); probado en el móvil por adb: la huella abre los códigos con la bóveda cerrada y la línea «Copia del…», Cancelar vuelve al inicio, segundo plano los cierra, el acceso directo existe solo con copia y su intent pide la huella. · `ui/codes/CodesScreen.kt` (nuevo), `nav/Navigation.kt` (`Screen.Codes`), `AppRoot.kt`, `OpenVaultScreens.kt` (menú de la bóveda), `ui/home/HomeScreen.kt` (botón), `ui/settings/SettingsScreen.kt` (interruptor «Códigos con huella» para la bóveda abierta, solo si hay biometría fuerte), `MainActivity.kt` + `AndroidManifest.xml` + `res/xml/shortcuts.xml` (acceso directo estático), cadenas en/es, `docs/PRIVACY.md` + traducción (la copia de los códigos), README en/es (función nueva).
  - Seguir la sección «La pantalla de códigos» del ADR-0017:
    - `BiometricPrompt` con `BIOMETRIC_STRONG` solo y `CryptoObject` cada vez que se abre sin bóveda, con un botón negativo «Cancelar»;
    - con varias bóvedas con copia, elegir una antes;
    - filas con título, emisor · cuenta, código y cuenta atrás (reutilizar `TotpFormat.kt`);
    - búsqueda;
    - tocar copia el código como recorte sensible (ClipboardGuard);
    - línea «Copia del <fecha>»;
    - en `ON_STOP`, poner a cero y cerrar.
  - Desde una bóveda abierta, la misma pantalla con los datos vivos, sin huella.
  - Mensajes de invalidación del ADR («abre la bóveda una vez con la contraseña maestra…»).
  **Terminado cuando** pasa `check` y, en el móvil (orquestador por adb):
  - activar la opción;
  - bloquear;
  - el acceso directo y el botón piden huella (el titular pone el dedo);
  - los códigos coinciden con los del PC;
  - salir de la app cierra la pantalla;
  - la captura sale negra con las capturas desactivadas;
  - quitar la bóveda borra el archivo (`run-as io.github.catlinux.keynexa.debug ls no_backup/codes`).

  Ejecutor: **AgentRelay, esfuerzo alto**, en dos tareas si no cabe en una (pantalla + navegación; ajustes + acceso directo + docs). Versión **1.21.0** (menor). CHANGELOG en/es, en «Added»/«Añadido».

- [x] **6. Revisión de seguridad de los pasos 3 a 5** (hecho 2026-12-10, 1.22.1; R17-R18 corregidos, A18-A21 aceptados, T31 hecho en Android; pendiente a mano: huella nueva registrada y elección entre dos bóvedas) · `docs/SECURITY_REVIEW.md` + traducción, `docs/THREAT_MODEL.md` + traducción (T31: de «Previsto» a lo hecho).
  - Hallazgos R17 y siguientes; riesgos aceptados A18 y siguientes.
  - Comprobar:
    - nada en claro en disco ni en registros;
    - puesta a cero;
    - AAD;
    - invalidación;
    - copia de seguridad excluida (`dataExtractionRules`/`fullBackupContent`);
    - FLAG_SECURE;
    - el acceso directo no abre nada sin huella;
    - el portapapeles.
  **Terminado cuando** los hallazgos están corregidos o aceptados por el titular. Ejecutor: **la propia sesión con Opus, esfuerzo alto**. Versión **1.21.1** (parche) si hay correcciones.

- [x] **7. Prueba previa del escritorio: ¿firma de Hello determinista?** (hecho 2026-12-10: sí, misma etiqueta SHA-256 de la firma de 256 B en dos procesos con el PIN; anotado en el ADR-0017) · solo un programa de prueba fuera del producto, o una prueba manual en `platform/windows`.
  - Firmar dos veces el mismo reto con la clave `KeyNexa.QuickUnlock` (ADR-0014) y comparar. Documentar el resultado en el ADR-0017 (en/es).
  - Si no es determinista, **parar**: el diseño del escritorio vuelve a Opus.
  **Terminado cuando** el resultado está anotado. Ejecutor: **la propia sesión con Sonnet, esfuerzo medio** (necesita al titular para el PIN). Sin versión.

- [x] **8. Pantalla de códigos en el escritorio** (especificado 2026-12-10 con Opus; diseño en la sección «Escritorio» del ADR-0017). Cuatro subpasos en orden, cada uno una tarea de AgentRelay; el orquestador revisa el diff y prueba con el PIN del titular los subpasos c y d.

  **Diseño común (no se cambia sin volver a Opus):**
  - Llave del escritorio por bóveda: par RSA-2048 **en software** (`KeyPairGenerator.getInstance("RSA")`). Archivo `<alias>.key` en la misma carpeta que la copia (`dirs.data/codes`), formato v1, enteros big-endian: byte versión `1`; int32 longitud + clave pública X.509 DER (1..1024 bytes); reto de 32 bytes; IV de 12 bytes; resto = AES-256-GCM (etiqueta de 128 bits) de la clave privada PKCS#8 DER. Tamaño total ≤ 8 KiB; cualquier otra forma se rechaza entera.
  - Llave que cifra la privada: `Hkdf.sha256(ikm = firma de Hello del reto, salt = reto, info = "KeyNexa codes key v1", 32)`. AAD del GCM = `"KeyNexa codes key v1"` (UTF-8) + alias (UTF-8) + bytes DER de la pública, para que la pública no se pueda cambiar sin que falle la apertura.
  - Hello: la misma credencial que el desbloqueo rápido (`container.hello`, `HelloSigner { hello.sign(it, windowHandle) }`); la separación la dan el reto aleatorio propio y el `info`.
  - Renovar la copia solo usa la pública (sin Hello). Si falta la llave o está dañada, `publicKey` lanza `GeneralSecurityException` y `CodesCopy` publica `KeyUnavailable`: en el escritorio **no** se recrea sola (haría falta Hello); Ajustes ofrece «Volver a activar con Windows Hello».
  - Abrir: firma de Hello → llave → PKCS#8 → `Cipher` RSA/ECB/OAEPPadding con `CodesCrypto.oaepSpec()` → `CodesCopy.open`. Cancelar no borra nada; un fallo de Hello (`HelloResult.Failed`) tampoco; solo una llave o copia ilegible (falta, forma mala, GCM falla) llama a `CodesCopy.invalidate` (borra copia y llave, mantiene la opción).
  - A poner a cero: firma, llave derivada, bytes PKCS#8, reto copiado; el objeto `PrivateKey` de la JCA no se puede borrar (como A8/A13).
  - Sin acceso directo en el escritorio (lista de saltos de Windows: queda en TODO). La copia descifrada se cierra y se pone a cero al volver atrás, al minimizar la ventana, al bloquearse la sesión de Windows o suspenderse, y tras los minutos de inactividad de Ajustes (si están a 0, 5 minutos).

  - [x] **8a. Mover la copia de los códigos a `platform/jvm`** (refactor sin cambio de comportamiento) · Ejecutor: AgentRelay, esfuerzo medio. Versión **1.22.2** (parche, interno). (hecho 2026-12-10, 1.22.2)
    - Mover de `apps/android/.../app/security/` a `platform/jvm/src/main/kotlin/io/github/catlinux/keynexa/platform/codes/` (paquete `io.github.catlinux.keynexa.platform.codes`): `CodesCrypto`, `CodesStore`, `CodesCopy` (+ `CodesOpen`, `CodesCopyProblem`), la interfaz `CodesKeyring` y una función pura `codesAliasFor(location)` con **la misma salida** que hoy (`"keynexa.codes."` + los mismos primeros caracteres hex de SHA-256 que `BiometricStore.aliasFor`; las copias ya escritas en el móvil deben seguir abriéndose). `BiometricStore.aliasFor(location, prefix)` puede quedarse o delegar.
    - Sus pruebas (`CodesCryptoTest`, `CodesCopyTest`) a `platform/jvm/src/test/...` con el mismo paquete; en Android una prueba que compare `codesAliasFor(x)` con `BiometricStore.aliasFor(x, "keynexa.codes.")` para varias ubicaciones.
    - `platform/jvm/build.gradle.kts`: `implementation(libs.kotlinx.coroutines.core)` (ya en el catálogo y registrada; no es dependencia nueva) y lo que haga falta para las pruebas.
    - `CodesKeys` (Keystore) se queda en Android e implementa la interfaz movida; actualizar imports en `AppContainer`, `AppRoot`, `LockedCodes`, `OpenVaultScreens`, ajustes, etc.
    - **Terminado cuando** `.\gradlew.bat check` pasa, ningún archivo de `platform/jvm` importa Android, y el diff solo mueve y cambia imports (más la prueba del alias). CHANGELOG en/es «Cambiado» (interno).

  - [x] **8b. Llave del escritorio para la copia** (hecho 2026-12-10, 1.22.3) · `platform/desktop/.../desktop/DesktopCodesKeys.kt` (nuevo) + `DesktopCodesKeysTest.kt`. Ejecutor: AgentRelay, esfuerzo alto. Versión **1.22.3** (parche, sin uso aún).
    - `class DesktopCodesKeys(dir: File, signer: HelloSigner, random: SecureRandom = SecureRandom()) : CodesKeyring` con `publicKey(alias)` (lee el archivo; lanza `GeneralSecurityException` si falta o está mal), `delete(alias)`, `has(alias)`, `create(alias): CodesKeyCreate` (`Created` | `Cancelled` | `Failed(reason)`; genera par y reto, firma, escribe con renombrado atómico; con cancelación o fallo no escribe nada) y `unwrap(alias): CodesKeyUnwrap` (`Ready(cipher)` | `Cancelled` | `Unreadable` | `Failed(reason)`). Formato y llave según el diseño común. `reason` nunca lleva valores.
    - Pruebas en JVM con un `HelloSigner` falso determinista (p. ej. HMAC del reto con una clave fija de prueba): crear y abrir una copia de `CodesCrypto` de punta a punta; cancelar no escribe; firma distinta (otro firmante) → `Unreadable`; archivo truncado, versión mala, longitud de pública fuera de rango, pública cambiada por otra (falla por AAD), GCM alterado → `Unreadable`; `Failed` del firmante → `Failed` sin borrar; las firmas y llaves derivadas se ponen a cero (comprobable con el firmante falso guardando el array que devuelve).
    - **Terminado cuando** `check` pasa y el diff solo toca esos dos archivos (y `VERSION`/CHANGELOG). CHANGELOG en/es «Añadido» (interno, sin uso).

  - [x] **8c. Opción y pantalla de códigos con la bóveda abierta (escritorio)** · `DesktopContainer.kt`, `DesktopSettingsScreen.kt`, `DesktopVaultTopBar.kt`/`DesktopVaultScreen.kt`, `DesktopCodesScreen.kt` (nuevo), `Main.kt`, cadenas en/es. Ejecutor: AgentRelay, esfuerzo alto. Versión **1.23.0** (menor). (hecho 2026-12-10, 1.23.0; falta la prueba con el PIN del orquestador)
    - Contenedor: `codesStore = CodesStore(dirs.data.resolve("codes").toFile())`, `codesKeys = DesktopCodesKeys(misma carpeta, HelloSigner { hello.sign(it, windowHandle) })`, `codesCopy` con su ámbito propio (hilo de E/S) y, como en Android, renovar cuando cambia la bóveda abierta (`!==`) y `forget` al quitar una bóveda de la lista.
    - Ajustes, sección Seguridad, solo si Hello está disponible y hay una bóveda abierta: interruptor «Códigos con Windows Hello» de esa bóveda. Activar: `codesKeys.create` en E/S (sale Hello) → `Created` → `codesCopy.enable`; `Cancelled` → sigue apagado; `Failed` → mensaje genérico. Desactivar: `codesCopy.disable`. Con la opción activa y `problem == KeyUnavailable`, botón «Volver a activar con Windows Hello» (create + refresh).
    - Menú o barra de la bóveda: «Códigos» abre `DesktopCodesScreen` con los códigos en vivo (`vault.codesSnapshot(now)`, puesto a cero al salir), igual que la pantalla de Android (`apps/android/.../ui/codes/CodesScreen.kt` como referencia de comportamiento, no de código: búsqueda, un reloj para toda la pantalla, clic para copiar por `container.clipboard` como secreto, cuenta atrás).
    - **Terminado cuando** `check` pasa y, en el PC, activar pide Hello y deja `<alias>.key` y `<alias>.codes` en `%LOCALAPPDATA%\KeyNexa\codes` sin texto en claro (prueba del orquestador con el PIN). README en/es (función), PRIVACY en/es (la copia y la llave en el escritorio), CHANGELOG en/es.

  - [x] **8d. Códigos con la bóveda cerrada, con Windows Hello (escritorio)** · `Main.kt`, `DesktopHomeScreen.kt`, `DesktopCodesScreen.kt`, un `DesktopLockedCodes.kt` (nuevo) si conviene, cadenas en/es. Ejecutor: AgentRelay, esfuerzo alto. Versión **1.24.0** (menor). (hecho 2026-12-10, 1.24.0; falta la prueba con el PIN del orquestador)
    - Inicio: botón «Códigos» si alguna bóveda conocida tiene copia (`codesCopy.hasCopy`, consultado en E/S); con una, la abre; con varias, diálogo de elección. Si esa bóveda ya está abierta, códigos en vivo.
    - Flujo: `codesKeys.unwrap` en E/S → `Ready` → `codesCopy.open` → pantalla con la línea «Copia del …»; `Cancelled` → inicio sin nada; `Unreadable` → `codesCopy.invalidate` + mensaje «La copia ya no se puede abrir (cambió Windows Hello). Abre la bóveda con la contraseña maestra y vuelve a activar Códigos con Windows Hello en Ajustes»; `Failed` → mensaje genérico sin borrar.
    - Cierre y puesta a cero según el diseño común (atrás, minimizar, bloqueo de Windows, suspensión, inactividad).
    - **Terminado cuando** `check` pasa y, en el PC con el PIN: abre con Hello sin bóveda, cancelar vuelve, minimizar cierra, códigos iguales a los del móvil. README en/es, CHANGELOG en/es, TODO en/es (quitar la línea de la pantalla de códigos si ya no queda nada; añadir la lista de saltos de Windows como pendiente).

- [x] **9. Revisión de seguridad del escritorio (pasos 8a-8d)** (hecho 2026-12-10 sin correcciones; A22-A25 pendientes de que el titular los acepte; probado por el titular en el PC con su PIN el 2026-12-10: funciona, archivos sin texto legible) · `docs/SECURITY_REVIEW.md` + traducción (R19+, A22+), `docs/THREAT_MODEL.md` + traducción (T31: escritorio hecho). Ejecutor: **la propia sesión con Opus, esfuerzo alto**. Versión parche si hay correcciones. Incluir como riesgo a valorar: otro proceso del mismo usuario de Windows puede cambiar la pública de `<alias>.key` y la siguiente renovación cifraría para su llave (cae en T23).
