# Laboratorio independiente

`dev.uwumouse.inputlab` tiene un UID distinto del mapeador. Solo observa lo que
Android entrega a su propia ventana. No contiene IPC hacia UwUMouse, permisos de
accesibilidad, inyección, red, captura de puntero ni reenvío de teclado/ratón.
Es uno de los laboratorios independientes del [inventario de 13 proyectos
Gradle](../../ARCHITECTURE.md); el APK de producción no depende de él.

Compilar desde `android`: `./gradlew.bat :inputlab:assembleDebug`.
Instalar usando siempre el serial confirmado:

```powershell
& $adb -s $serial install -r ..\build\inputlab\outputs\apk\debug\inputlab-debug.apk
& $adb -s $serial shell am start -n dev.uwumouse.inputlab/.InputLabActivity
& $adb -s $serial logcat -s UwuInputLab:I '*:S'
```

El lienzo usa coordenadas lógicas de la ventana de borde a borde; oculta barras
con restauración transitoria del sistema y muestra dimensiones, display e insets.
No cambia resolución, densidad ni rotación del sistema. En pantalla completa la
región de juego es `[0,width] × [0,height]`. Multiventana y displays externos
requieren otra calibración y siguen pendientes de prueba.

Referencias normalizadas: joystick `(0.23,0.70)`, radio `0.12 × width`; cámara
`x=0.50..0.90, y=0.30..0.80`; acción `(0.82,0.82)`. Los dedos se pintan con ID,
coordenadas y color estable. Se validan conjuntos de punteros, índices y downTime.
Una liberación parcial debe incrementar el contador manteniendo los otros dedos.
El validador también rechaza una pulsación cuyo índice apunte a un ID ya activo,
`POINTER_UP` con un solo puntero y `UP` con varios punteros. Sus pruebas JVM están
en `src/test` y se ejecutan con `./gradlew.bat :inputlab:testDebugUnitTest`.

Las teclas WASD/ESPACIO y los eventos de ratón recibidos se cuentan como posibles
fugas solo si esos controles están asignados en la sesión. El laboratorio no
conoce el estado del mapeador y no presupone si un evento es físico o sintético.
Para evaluar fugas hay que delimitar la sesión y restar la línea base de eventos
observados antes de activar el mapeador. La ruta nativa puede reenviar de forma
deliberada teclas sin asignación; recibirlas no demuestra una fuga de controles
asignados. El contador de ratón filtra exclusivamente
`SOURCE_MOUSE` y `SOURCE_MOUSE_RELATIVE`; no cuenta joystick ni stylus como ratón.

Cada transición táctil escribe `UwuInputLab`: secuencia, acción, índice, IDs,
coordenadas, downTime, eventTime, receiptUptime, fuente y dispositivo. Los movimientos
se retienen en memoria circular (256 muestras), sin disco ni log por movimiento.
Los contadores y muestras representan callbacks recibidos. Cada `ACTION_MOVE`
indica su `historySize`, y el bloque `moveHistory` resume los callbacks con
historial y el total de posiciones históricas. Estos datos no permiten inferir Hz
físicos del periférico.
Mientras la Activity está reanudada, solicita un snapshot cada 500 ms, incluso sin
eventos nuevos. El botón **Guardar resumen** y `onPause` también solicitan uno.
El hilo de la vista copia las listas de muestras, transiciones e historial en
el mismo instante que los contadores. Sus elementos conservan los valores
inmutables del callback. El hilo de escritura convierte estas copias a JSON
y formatea el texto completo para que la recepción de los siguientes toques
pueda continuar. La sonda de dibujo mantiene su estado en el hilo de la vista.
La escritura asíncrona mantiene solo una operación activa y una pendiente,
sustituye resúmenes anteriores y publica el mismo contenido en
`files/input-lab-live.json` y `files/input-lab-summary.json`. Incluye el resumen
propio y las últimas 256 muestras; no es un historial completo de la sesión.
`observationId`, `activityId`, `capturedUptimeMs`, `snapshotNumber`, el foco y el
estado de Activity permiten comprobar que el archivo pertenece a la observación
actual y sigue actualizándose. Se puede extraer del APK debug:

```powershell
& $adb -s $serial shell run-as dev.uwumouse.inputlab cat files/input-lab-summary.json
```

`MotionEvent.eventTime`, `downTime` y `SystemClock.uptimeMillis()` comparten base
monotónica en milisegundos. `receiptUptime-eventTime` mide únicamente entrega del
evento a esta ventana; no mide latencia del periférico ni tiempo hasta el fotón.
La pintura, las copias y los logs de transición de este observador añaden coste de
instrumentación. No usar sus cifras como benchmark de juego sin comparar esa carga.
El observador proporciona evidencia de recepción; su implementación y sus pruebas
JVM no acreditan por sí solas el recorrido físico de la nueva captura nativa.

## Trayectoria de los movimientos

Al iniciar una Activity nueva con `--ez moveHistoryProbe true`, se guardan hasta
512 posiciones históricas asociadas con los últimos 256 callbacks. Cada posición
conserva `sequence`, `historyIndex`, timestamps y coordenadas por ID. Para
reconstruir una trayectoria, se lee el historial por `historyIndex` antes de la
posición actual del callback con la misma `sequence`. Los intervalos entre
callbacks se calculan con sus tiempos de recepción. Las posiciones históricas de
un callback se reciben juntas.

`moveHistory.callbackGaps` cuenta los intervalos entre callbacks de movimiento
del mismo gesto en toda la observación, incluso si se descartan sus posiciones
del búfer. También guarda el intervalo máximo y sus tiempos de recepción.

Mientras hay dedos activos, el snapshot pasivo difiere la lista de posiciones y
publica sus contadores. El snapshot tras la liberación incluye la lista. Los
contadores indican posiciones omitidas por el límite o por haber salido su
callback del búfer. El registro de posiciones está desactivado por defecto.

## Medición opcional de dibujo

Una compilación con instrumentación permite iniciar una Activity nueva con
`--ez latencyProbe true --ei latencyProbeSeconds 30`. La ventana admite 1–60 s,
retiene hasta 4096 callbacks y añade `latencyProbe` al resumen. Registra el timestamp
actual del evento, su recepción y la terminación de los comandos CPU de `onDraw`.
Solo el último estado táctil y de mouse usado en cada frame recibe un timestamp de
dibujo; los callbacks reemplazados se identifican por separado. No es presentación
de GPU, tiempo hasta pantalla ni latencia hasta el fotón.

Las listas completas se publican al terminar la ventana o solicitar un resumen;
los snapshots pasivos durante la captura conservan solo metadatos del probe para
reducir el coste de serialización. El modo queda desactivado por defecto. Instalar
una actualización requiere la misma firma que el laboratorio instalado.

## Retorno de la cámara en recorridos de ida y vuelta

Desde la raíz del proyecto se puede analizar una o varias capturas completas
del receptor de pruebas con informes UHID en pares equilibrados.

```sh
python tools/analyze_mouse_return.py RUTA_CAPTURA --output retorno.json
```

Cada directorio contiene `source-report.json`, `result.json`, `uwu-before.json`,
`uwu-after.json`, `receiver-before.json` y `receiver-live.json`. La herramienta
comprueba el recuento y el signo de los informes por sentido, la sesión de
captura y la continuidad de la observación. Solo admite la cámara 9 como único
contacto. Cruza las transiciones con la sonda y rechaza pérdidas, cancelaciones
y secuencias incompletas. Un UP posterior al plazo de la sonda solo se admite
si es el único evento adicional y coincide con el último evento y la última
transición del receptor. Se marca con `finalReleaseAfterProbe`.

El resultado contiene deltas por contacto y el balance total X e Y en píxeles.
El reposicionamiento del dedo en el ancla queda fuera del balance. Conviene
examinar todos los contactos, ya que los errores opuestos pueden cancelarse
en la suma. La prueba no mide la orientación de la cámara dentro del juego.
