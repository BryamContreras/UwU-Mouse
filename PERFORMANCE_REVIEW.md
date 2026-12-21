# Revisión de rendimiento — 9 y 10 de noviembre de 2026

Revisión del recorrido evdev → JNI/Binder → cola del motor → composición táctil →
guardián → pipe → inyector, junto con cámara, transiciones, overlays, editor,
monitor de rendimiento y ciclo de vida de Flutter. Los cambios locales previos
se conservaron.

## Cambios aplicados

| Área | Problema encontrado | Cambio |
| --- | --- | --- |
| Captura C++ | El lector despertaba cada 100 ms sin entrada; el watchdog comprobaba la lease cada 25 ms. | Esperas hasta el vencimiento de la lease o del lote de movimiento. `eventfd` conserva la respuesta inmediata a parada y cambio de frecuencia. El watchdog independiente sigue liberando dispositivos aunque el callback quede bloqueado. |
| Pipe del inyector | Cada envío y ACK despertaban al watchdog aunque ampliaran o cancelaran su plazo. | Se despierta al iniciar desde reposo o adelantar un vencimiento. Conserva los límites de cada operación y la terminación del worker bloqueado. |
| Cursor confiable | Un `Runnable` por posición podía acumular trabajo visual con ratones rápidos. | Un buzón con la última posición y una entrega pendiente por frame, validada con el token del cursor. Los clics y contactos mantienen su recorrido y orden. |
| Cursor de la app | Invalidaciones repetidas de animación para cada movimiento. | Un callback de dibujo pendiente; se omiten posiciones idénticas y se cancela al desmontar la vista. Los colores se preparan al crearla. |
| Cámara genérica | Despertador cada 350 ms aun sin dedo activo, antes del primer movimiento o después del retiro por inactividad. | Se suspende sin contacto ni reinicio pendiente. Conserva la fase temporal, el retiro por inactividad y el reinicio de 15 ms. Free Fire conserva su política. |
| Composición táctil | Búsquedas con iteradores por muestra y envío de MOVE cuando todos los contactos regresaban a su posición ya enviada dentro del lote. | Búsqueda indexada y supresión de ese MOVE redundante. Cada muestra sigue integrándose y los cambios de contacto siguen vaciando el movimiento pendiente. |
| Worker de inyección | Array temporal para validar acciones y copia de `TouchFrame` por MOVE. | Validación directa y reutilización del frame recibido para mantener el estado del MOVE aceptado. |
| Ventanas y arrastres | Relayout y refresco visual aunque el píxel final no cambiara. | Burbuja, menú y monitor actualizan sólo cuando cambia la posición. Los snapshots que cambian sólo su imagen no provocan relayout del backend. |
| Editor | Listas, triples, puntos, rectángulos y métricas temporales durante el dibujo de marcadores. | Geometría reutilizable, etiquetas de tecla cacheadas y dibujo directo. |
| Monitor FPS | Cada alternancia de visibilidad creaba un executor; una llamada Binder bloqueada podía sobrevivir al cierre. | Una sola vía reutilizable, máximo una muestra en vuelo, último destino vigente y una entrega pendiente. El hilo expira tras 10 s sin trabajo; al ocultar se cancelan las tareas futuras. |
| Activación Flutter | El timer seguía despertando en segundo plano aunque evitara consultar el backend. | Se cancela al salir de primer plano y se crea uno al regresar. |
| Diagnósticos de latencia | Contadores `Int` crecientes e interpretación del buffer de 512 muestras como si admitiera hasta 2048, añadiendo ceros al crecer la copia. | Rings con índice y tamaño acotados a su capacidad real. Ordenación de arrays primitivos sobre snapshots separados del bloqueo del motor. |

Estos ahorros describen operaciones eliminadas en el código. No equivalen a una
reducción medida de latencia hasta la imagen, consumo o temperatura.

## Procesos, colas y tareas que se conservan

- La app mantiene el worker del motor; el proceso shell aloja captura y guardián,
  y el inyector conserva su proceso separado. Esta separación sostiene los
  permisos, la recuperación y la liberación de entradas si falla un consumidor.
- La cola del motor admite 256 entradas; cada lote de movimiento, hasta 256
  muestras. El registro opcional de latencia usa 4096 posiciones y termina en un
  máximo de 60 s. No se encontró un historial creciente en esas rutas.
- El host mantiene límites adicionales de callbacks/muestras antes de main;
  saturarlos detiene la captura en vez de acumular entrada indefinidamente.
- Macros, repetición, cadencia y acciones de cursor conservan tareas acotadas y
  cancelación al terminar o cambiar de sesión. No se añadieron ráfagas para
  reproducir períodos de repetición perdidos.
- Se conservan las comprobaciones de foco/contexto, generación, modo de puntero,
  identidad de captura, ACKs por entrega y el diario de recuperación. El camino
  directo de cámara sigue sin adelantar una tecla o botón pendiente en main.
- La consulta periódica de ventanas y las comprobaciones de overlays siguen
  siendo necesarias mientras se usan. La consulta de WMS ya suspende sus dumps
  tras vencer la demanda. El monitor FPS consulta SurfaceFlinger únicamente
  mientras se muestra; mostrarlo tiene un coste adicional deliberado.

## Verificación

Se añadieron casos de cámara sin contacto, reinicio pendiente y fase temporal;
10.000 lotes táctiles que regresan a su posición; 100.000 posiciones de cursor;
buffers de latencia tras múltiples vueltas y reinicios; y 1.000 alternancias de
monitor con una muestra bloqueada. También se comprueban entregas antiguas,
cancelación, excepciones y pausa/reanudación de Flutter.

Resultados de la etapa inicial de optimización, antes de los cambios posteriores
de interfaz, cierre de sesión y repetición en bucle:

- `scripts/Build.ps1 -Release`: completado correctamente; incluye análisis
  Flutter, pruebas, lint Android y construcción del APK.
- Flutter: análisis sin incidencias y **81 pruebas correctas**.
- JVM: **858 pruebas, cero fallos y cero omitidas** en los informes de los módulos
  comprobados por el script; Gradle reutilizó tareas que seguían vigentes.
- Herramientas Python: **21 pruebas correctas**; comprobación de arquitectura y
  ABI JSON de producción correctas.
- C++: **16 comprobaciones correctas** con g++ en Debian/WSL. Incluyen espera
  real, parada, renovación, vencimiento sin consumidor y parada previa a la
  espera. El harness también pasó 25 repeticiones consecutivas, sin fallos.
- APK release construido para las tres arquitecturas configuradas. Comprobación
  de sus **15 bibliotecas nativas** correcta, incluido el requisito de páginas
  de 16 KB en las arquitecturas de 64 bits.
- `git diff --check`: correcto.

APK: `build/app/outputs/flutter-apk/app-release.apk`. Logs de la ejecución completa
y del harness: `build/performance-release-build.log` y
`build/performance-native-tests.json`. Un intento inicial de lint encontró rutas
Windows sin escapar en `android/local.properties`; el script oficial las
normalizó y la ejecución final de lint pasó.

### Comprobación posterior de la actualización

La compilación local que incorporó las mejoras de cierre e interfaz y el bucle
de repetición aprobó **103 pruebas Flutter** y **901 pruebas JVM**, con cero
fallos u omitidas en los informes de los módulos. `scripts/Build.ps1 -Release`
completó análisis, pruebas, lint y APK; el guard de ABI JSON inspeccionó 139
clases. La compilación desde cero y los mismos controles se completaron también
con el identificador nuevo `dev.uwumouse.app` de 0.3.4. Las 16 comprobaciones
C++ de captura volvieron a pasar con g++ en Debian/WSL.

El APK se instaló en el teléfono y se comprobó el bucle con un perfil temporal
en memoria y el receptor InputLab independiente. Continuó después de soltar,
venció el temporizador de un segundo, se detuvo con otra pulsación y se canceló
al pausar. El receptor acumuló **47 eventos táctiles**, cero errores de secuencia
y cero contactos pendientes. El motor terminó sin tareas de repetición activas;
los perfiles guardados se conservaron y la app de laboratorio temporal se retiró.
Fue entrada sintética a través del compositor e inyector reales, no una partida
de varias horas ni una medición de latencia hasta la imagen.

## Validación física pendiente

### Cámara reversible y entrada bajo carga: 0.3.6+44

La revisión del 10 de noviembre encontró un residuo de aproximadamente 3,97
píxeles táctiles en una pareja `+100, -100` de Free Fire, debido a la aproximación
por muestra de una ganancia dependiente de la posición. La integración reversible
de la curva y su suma compensada eliminan ese residuo sobre entradas admitidas.
También se consume la primera muestra después de confirmar el DOWN, incluida
la vuelta de Suspender. No se modifica la sensibilidad guardada; el recorrido de
reportes grandes cambia respecto de la aproximación anterior.

Las muestras aisladas ya usan la misma admisión directa que los lotes, sin arrays
por muestra. Bajo carga, el consumidor une hasta 256 muestras contiguas sin
cruzar controles, modo o generación. La cámara descarta movimiento con más de
100 ms desde su timestamp `CLOCK_MONOTONIC`, conserva las muestras recientes
y limpia el historial de precisión sin soltar M1. Los registros de edad tienen
capacidad fija y distinguen muestras vencidas de timestamps inválidos.

`scripts/Build.ps1 -Release` completó análisis, **103 pruebas Flutter y 932 JVM**,
lint de todos los módulos, APK, ABI JSON de 143 clases y alineación de 16 KB.
Un harness del controlador actual procesó **36 millones de muestras**, con dos
horas virtuales por caso a 250/1000 Hz, lotes de 1/4 y precisión activada y
desactivada. Los lotes producen las mismas coordenadas finales. Las parejas
opuestas de 1, 10, 100 y 400 unidades tuvieron residuo táctil cero; se verificaron
además saturación, inversión y renovación. Es una simulación de algoritmo en el
ordenador, sin planificación Android, temperatura ni latencia hasta imagen.

En el Samsung Android 14 con DeX conectado, el diagnóstico `labCamera` utilizó
un perfil RAM y el receptor InputLab independiente en las pantallas **0 y 2**.
Cada prueba recibió **23 eventos**, hasta tres contactos, cero errores y cero
contactos pendientes. Los marcadores de transiciones confirmaron el retorno
exacto tras la pareja opuesta y el lote, descarte de una muestra de 300 ms y
renovación de cámara con el joystick inmóvil. No se inyectó esta secuencia en un
juego ni se modificaron perfiles guardados. Evidencia privada en
`evidence/camera-0.3.6/`; validación local en
`build/camera-optimized-final-validation.log` y
`build/camera-optimized-results.jsonl`.

### Resolución personalizada: 0.3.7+45

El ajuste de Sistema utiliza operaciones frías de WMS, fuera del monitor del
inyector. No añade consultas de resolución a la cámara, al dibujo ni al bucle de
entrada. La app y el backend conservan como máximo una operación en vuelo y
trabajo pendiente acotado; sus workers expiran tras diez segundos sin trabajo.
El formulario no retiene vistas cerradas mientras espera un resultado. Desde
0.3.8+46 reside en Sistema: libera la captura al editar y no abre otra Activity.

La compilación release completó **103 pruebas Flutter y 964 pruebas JVM**,
incluidas 32 nuevas de resolución con acceso WMS, procesos y diario simulados. Cubren
verificación, rollback, identidad reutilizada, override previo, cambio externo y
admisión con contactos/teclas/captura pendientes, cierre de productores heredados
y restauración parcial. También aprobaron lint,
arquitectura, ABI JSON de 143 clases y la alineación de las bibliotecas nativas.
La suite de framework incorpora una undécima prueba que modifica únicamente
una pantalla virtual propia, restaura su tamaño y comprueba que no cambien la
principal ni otra pantalla virtual.

### Partidas prolongadas

La revisión y las pruebas automáticas no certifican estabilidad durante horas.
Falta ejecutar una partida prolongada con el APK optimizado y el mismo perfil,
frecuencia, periféricos y condiciones térmicas, comparando intervalos equivalentes
con monitor FPS activado y desactivado.

Conviene registrar CPU y memoria de los procesos propios, número de hilos,
profundidad y edad de cola, percentiles de IPC, renovaciones de captura y estado
de contactos. Los scripts existentes `scripts/Measure-OwnProcesses.ps1`,
`scripts/Measure-InputLatency.ps1` y `scripts/Measure-NativeCaptureRate.ps1`
permiten observaciones delimitadas; sus percentiles internos no miden la latencia
desde el ratón hasta la imagen.

Con una sesión de cámara activa, la prueba de captura recorre las seis tasas del
selector y registra muestras/s, lotes/s y envíos táctiles/s. `-MeasureLatency`
mide el p99 entre enviar un MOVE y recibir la respuesta del inyector en una
ventana separada para cada tasa. El informe incluye el número de pares y las
sobrescrituras de la sonda. Usa el mismo patrón de ratón en cada intervalo.

```powershell
.\scripts\Measure-NativeCaptureRate.ps1 -Serial '<serial>' -ApplicationId dev.uwumouse.app `
    -MeasureLatency -Destination 'evidence\captura-por-tasa.json'
```

En esa sesión deben comprobarse pausas largas, WASD/M1/M2 simultáneos, cambio
cámara/cursor, menú, guardar/cancelar edición, pérdida de foco, desconexión del
periférico y cierre sin contactos pendientes. La instalación y la prueba breve
de repetición descritas arriba no sustituyen esa observación prolongada.

## Cámara continua en el S22 Ultra, 18 de diciembre de 2026

Se reprodujo una inversión que desaparecía al agrupar los informes de un mismo
lote. Si cada paso de vuelta era inferior a 0,25 px, el extremo podía perderse
aunque la excursión superase 2 px. El compositor acumula ahora pasos consecutivos
de retorno, conserva el extremo aunque otro dedo mueva el joystick y sigue
limitando la entrega a un punto de giro adicional por lote. Las pruebas de
`UwUCameraControllerTest` cubren ruido, cancelación y el retorno en dos ejes.

En el receptor Android, tres series con la curva de Free Fire cerraron en el
par de coordenadas inicial tras 15 840 informes. En Entrenamiento, la misma
cantidad de cuentas de ida y vuelta dejó una desviación visual medible. La
comprobación del punto final del contacto y la de la escena son independientes.
En particular, para recorridos de más de media vuelta hay que seguir las vueltas
completas del minimapa al medir la amplitud.

Los p99 al primer MOVE en el receptor genérico fueron 31,78, 38,18 y 35,20 ms
a 250, 500 y 1000 Hz, respectivamente, en la primera serie de la compilación
final. En la original dieron 34,10, 30,32 y 34,69 ms. Los intervalos entre MOVE
en giros sostenidos a 250 Hz bajaron a 21,55 ms en p99, con un máximo de 41,53 ms
dentro del mismo contacto. No se mantuvieron los ensayos que elevaban la
prioridad de los hilos. El espaciado experimental de drenaje sigue en cero.
Conviene medir por separado la consulta de foco y el coste de inventariar las
ventanas. En la última serie larga coincidieron 50 de las 51 verificaciones de
foco de al menos 10 ms retenidas por la sonda con una lectura de ventanas.

El informe local de la sesión se encuentra en
`evidence/s22-retorno-20261218/informe.md`. Las grabaciones del dispositivo
y los datos de diagnóstico se conservan fuera del control de versiones.

## Análisis del inventario de ventanas, 18 de diciembre de 2026

El S22 produjo un inventario de unos 335 000 caracteres en InputLab,
con un historial extenso tras los campos utilizados. Se reutilizan las
expresiones de visibilidad y se evita aplicar expresiones regulares al historial
cuando una búsqueda literal en todo el sufijo descarta marcadores duplicados.
La lectura del servicio Android y la comprobación independiente de pantallas
siguen completas.

Con 100 pares de análisis sobre los mismos documentos en el teléfono, el p50
del lector pasó de 5,759 a 2,022 ms y el p99 de 13,398 a 3,316 ms. Coincidieron
los metadatos devueltos y los resultados de otros 1440 casos sintéticos.
Estos tiempos miden únicamente el análisis local. En los giros sostenidos
el p99 entre MOVE pasó de 25,01 a 23,79 ms y el máximo permaneció en torno a
50 ms. A 250 Hz el p99 al primer MOVE combinado de dos rondas pasó de 31,78
a 33,78 ms y a 500 Hz pasó de 33,36 a 35,18 ms. A 1000 Hz bajó de 39,53
a 33,53 ms en una única toma por versión. El cambio reduce trabajo de procesamiento y todavía necesita
validación de latencia antes de recomendarlo para el teléfono.

Se descartó una variante que adelantaba la consulta durante pausas del ratón.
Los detalles y resultados por frecuencia se encuentran en el informe local
`evidence/s22-ventanas-20261218/informe.md`.

## Primer movimiento y coste del receptor, 21 de diciembre de 2026

El trabajo de InputLab se separó del tiempo del mapeador. Al publicar cada
resumen se copian las referencias de las muestras inmutables antes de volver
a recibir contactos. El hilo de escritura convierte esas copias y las
transiciones a JSON y prepara el texto. La vista sigue tomando en el hilo
principal los valores de los contadores, la sonda de dibujo y el estado de
la ventana. Se mantienen las dos publicaciones atómicas y la cola acotada.

En el S22 Ultra se compararon dos compilaciones del receptor de laboratorio
con el mismo APK de UwU en vertical, a 1440 × 3088. Con 170 inicios por
variante y una fuente UHID de 500 Hz, el coste mediano de preparar cada
resumen en el hilo principal durante el movimiento bajó de 17,54 a 1,18 ms.
El p99 entre el inicio de cada ráfaga y la recepción del primer MOVE pasó
de 30,83 a 25,68 ms, con máximos de 32,33 y 37,57 ms. El mapeador fue el
mismo. Conviene repetir las referencias de otros productos con el mismo
receptor antes de comparar sus latencias.

La herramienta `tools/analyze_mouse_onset.py` revisa las capturas de
ráfagas aisladas con la sonda de etapas habilitada. Cada directorio de
entrada necesita `source-report.json`, `result.json`, `uwu-before.json`,
`uwu-after.json`, `receiver-before.json`, `receiver-live.json`,
`stages-start.json` y `stages.json`. Este último contiene el identificador de
la ejecución y todas las páginas de registros ordenadas por secuencia.
El ensayo usa cuatro informes por sentido, una pausa de 150 ms y ventanas
de 125 ms. Se descartan fases cuya tardanza de la fuente alcanza el mayor
valor entre 2 ms y un periodo. Un movimiento ausente, una pérdida de
captura o una secuencia rota invalidan el ensayo.

```powershell
$base = "evidence/s22-primer-movimiento-20261218"
python -B tools/analyze_mouse_onset.py "$base/r21-500" "$base/p21-500" --output "$base/etapas-500.json"
```

Las tablas `newContact` y `held` separan aperturas y contactos ya activos.
`sourceToSubmit` termina en el primer envío de MOVE y abarca la apertura
si hubo DOWN. `submitToAck` cubre la llamada síncrona al backend. El
receptor puede procesar el contacto antes de que la llamada retorne.
Por eso `receiptMinusAck` conserva el signo. Android puede agrupar eventos
de la misma ráfaga. No se suman percentiles de distintas distribuciones.
El tiempo de respuesta visible del juego y la latencia del ratón físico
requieren mediciones independientes.

### Prioridad del hilo de entrada

En horizontal a 3088 × 1440 se repitió el ensayo con el receptor corregido
y sin la sonda interna de etapas. Se midió el tiempo al primer MOVE en el
receptor. Se conservó `THREAD_PRIORITY_FOREGROUND` para `UwUMouseEngine`.

| Fuente | p99 de referencia | p99 con THREAD_PRIORITY_DISPLAY | Fases válidas por versión |
|---|---:|---:|---:|
| 250 Hz | 25,68 ms | 37,33 ms | 170 y 170 |
| 500 Hz | 25,36 ms | 24,02 ms | 166 y 169 |
| 1000 Hz | 24,97 ms | 35,65 ms | 169 y 169 |

La ventaja a 500 Hz no se repitió en las otras frecuencias. En los cinco
tramos largos válidos para ambas versiones, el p99 entre movimientos fue
de 16,72 y 16,68 ms. Cada versión entregó las 6000 muestras de la fuente.
En la referencia coincidieron con lecturas de ventanas o pantallas 56 de
las 57 consultas de foco de al menos 10 ms retenidas por el diagnóstico.

En otra sesión con la sonda de etapas a 500 Hz se midieron 48 aperturas de
contacto de la referencia. La mediana hasta el primer MOVE fue de 18,76 ms,
frente a 14,48 ms en 47 cambios de dirección con el contacto activo.
El DOWN tardó 6,52 ms de mediana en confirmarse. Entre la confirmación y
el envío de MOVE transcurrieron 0,11 ms de mediana. La política de inicio
del perfil genérico difiere de la de Free Fire. El informe completo se
encuentra en `evidence/s22-primer-movimiento-20261218/informe.md`.

## Apertura de contacto y lectura de ventanas en el S22, 21 de diciembre de 2026

Se ensayaron la referencia del proyecto A, la variante B con lector reutilizable
e historial de DOWN, y la candidata C que además adelanta la respuesta ordinaria
del inyector y reduce el trabajo de selección del búfer y de validación de
coordenadas. El APK que tenía el teléfono al empezar es distinto de A.
Se restauró ese APK al terminar porque los resultados por frecuencia son mixtos.

Las 29 sesiones entregaron al motor 40 280 informes de movimiento sin descartes
ni vencimientos. Para cada frecuencia se agruparon dos tandas por versión,
orden A, C, C, A, con una toma intermedia adicional de B. El p99 usa el rango
más próximo sobre los tiempos individuales desde el primer informe virtual
hasta el primer MOVE en el receptor de 3088 × 1440. Se excluyeron arranques
tardíos del generador y se mantuvo desactivada la sonda de etapas en esta tabla.

| Hz | Arranques A / C | p50 A / C (ms) | p95 A / C (ms) | p99 A / C (ms) | Máximo A / C (ms) |
|---|---:|---:|---:|---:|---:|
| 250 | 340 / 340 | 14,50 / 14,28 | 20,34 / 20,23 | 22,65 / 30,19 | 45,28 / 39,13 |
| 500 | 338 / 338 | 14,83 / 14,25 | 20,32 / 20,39 | 27,98 / 23,71 | 29,71 / 33,97 |
| 1000 | 338 / 340 | 14,74 / 14,86 | 22,49 / 20,48 | 33,24 / 32,28 | 42,07 / 35,79 |

En 96 DOWN por variante, el p95 interno desde la consulta de foco hasta el
registro de la confirmación bajó de 11,07 ms en B a 8,69 ms en C. La mediana
entre el retorno de Android y la confirmación fue de 0,284 y 0,287 ms. No se
pudo aislar una ventaja al adelantar la respuesta. El p95 de foco pasó de
7,01 a 4,04 ms. En los giros prolongados el p99 entre MOVE pasó de 16,71 a
16,88 ms de A a C y el máximo de 49,56 a 33,48 ms. En las inversiones rápidas
el p99 subió de 9,72 a 16,48 ms en una única toma por versión.

En 26 de 35 arranques de al menos 25 ms se encontró un MOVE lento cuya
comprobación de foco duró al menos 10 ms y empezó durante la lectura Binder
de ventanas o pantallas. Hubo coincidencias en 68 de los otros 1999 arranques.
El intervalo de observación también aumenta con la latencia. La correlación
orienta el diagnóstico y por sí sola no demuestra causalidad.

En 120 pares de lecturas locales de los mismos documentos, la mediana de
lectura y decodificación UTF-8 pasó de 1,341 a 0,756 ms. Los bytes asignados
por operación bajaron de 2 244 608 a 335 872 en la mediana. El ensayo excluye
el coste de generar el documento en Android. En la comprobación aislada de
coordenadas coincidieron las seis series de 512 decisiones de admisión.
Con un contacto en pantalla la mediana pasó de 53,0 a 10,9 ns por cuadro.

El receptor genérico emplea la primera muestra para crear el contacto.
El balance horizontal al final de la serie rápida fue de −21 px en A y C.
La cámara de Free Fire sí integra esa muestra. La prueba JVM de reproducción
de cinco secuencias a cinco sensibilidades comprobó que el último MOVE enviado
vuelve al DOWN en las 815 idas y vueltas. El resultado se limita al motor.
La rotación visible y la comparación con GG Mouse requieren pruebas en el juego.
Se conservan los resultados por tanda en `evidence/s22-foco-20261221/informe.md`.

## Retorno tras el primer informe y el reinicio de borde, 21 de diciembre de 2026

La referencia de esta serie es la candidata C del ensayo de apertura anterior.
En el receptor genérico se perdía la primera muestra al crear cada dedo.
Con 30 cuentas y ganancia 0,7 eso dejaba 21 px tras la secuencia rápida.
El motor ahora consume la primera muestra física dentro del área después de
confirmar el DOWN. Las inversiones de cámara genérica comparten el límite de
un MOVE adicional por lote que ya se aplicaba en Free Fire.

Se conserva la pausa de 15 ms al cruzar el borde. En la primera variante
el movimiento se descartaba si la primera muestra acumulada había caducado.
Una vuelta dejó un error de 4,2 px. Con la comprobación de continuidad desde
la última muestra, las tres tandas de 6000 informes cerraron con un balance
horizontal de −0,001 px por tanda. Las 96 aperturas independientes de la
candidata acabaron exactamente en el ancla. El analizador separa los contactos
al medir el balance para evitar que el salto de ancla se cuente como movimiento.
En el perfil genérico se siguen descartando muestras obsoletas e incompatibles.

En Free Fire, que ya consumía el primer informe y conserva el contacto continuo,
se acotó el residuo de Newton para evitar una evaluación de la integral en pasos
pequeños. Las 4 644 864 muestras de comparación aislada en Android coincidieron
en Double y Float. La mediana mejoró en cuatro de seis patrones. En los otros
dos aumentó en 0,311 y 2,348 ns por muestra. La lectura de la respuesta táctil
completa de 37 bytes bajó de 146,9 a 66,9 ns de mediana en memoria. El ahorro
es pequeño frente al tiempo de foco y despacho.

En la segunda versión de diagnóstico de pausas se calibra el desfase entre
los relojes de actividad y tiempo transcurrido. El cruce cuenta también las
consultas iniciadas antes del intervalo si se verifica el solapamiento con
ambos extremos de la calibración. El peor intervalo de cada tanda larga final
coincidió con una consulta de foco lenta durante una lectura de ventanas o
pantallas. Los intervalos máximos fueron 41,23, 49,55 y 33,03 ms.

### Latencia de las ráfagas con la cámara genérica

Cada APK de la tabla tiene dos tandas por frecuencia. La referencia abrió y
cerró la comparación. Se agruparon los tiempos individuales, desde el primer
informe virtual hasta el primer MOVE recibido, con la sonda interna apagada.
La sensibilidad fue de 0,70 en ambos ejes. Se usaron 340 fases válidas a 250
y 500 Hz y 339 a 1000 Hz por versión.

| Hz | p50 referencia / final (ms) | p95 referencia / final (ms) | p99 referencia / final (ms) | Máximo referencia / final (ms) |
|---|---:|---:|---:|---:|
| 250 | 15,01 / 13,73 | 19,93 / 19,52 | 33,59 / 28,91 | 53,51 / 32,06 |
| 500 | 14,78 / 14,40 | 21,67 / 19,74 | 34,50 / 26,64 | 44,44 / 35,71 |
| 1000 | 14,60 / 14,29 | 20,29 / 19,25 | 33,34 / 29,93 | 44,81 / 40,48 |

Los arranques por encima de 33,33 ms bajaron de 12 a 4 sobre 1019 por
versión. En la candidata, 11 de 17 latencias de al menos 25 ms coincidieron
con comprobaciones de foco de MOVE de al menos 10 ms durante una lectura
de ventanas o pantallas. En el resto se observaron 32 coincidencias de 1002.
La diferencia entre p99 y mediana aún abarca de 12,24 a 15,64 ms. Esa
dispersión no constituye una predicción del tiempo que se podría ahorrar.
Una repetición dio 21,90 ms de p99 a 250 Hz y otra 30,66 ms con el mismo APK.

La gráfica y el desglose por tanda se guardan en
`evidence/s22-contencion-20261221/resultados.html` y
`evidence/s22-contencion-20261221/informe.md`. Las cifras corresponden al
receptor de laboratorio. El comportamiento de Free Fire y la comparación
con GG Mouse requieren mediciones separadas. No se modificaron los plazos
de seguridad del inventario de ventanas.

En las ráfagas de mayor amplitud (120 cuentas por sentido a 500 Hz) el p99
empeoró de 26,17 a 35,49 ms sobre 140 arranques por versión. Los dos valores
más altos de la candidata, 35,49 y 42,82 ms, fueron los contactos iniciales
de cada tanda. En las 138 ráfagas con contacto activo el p99 bajó de 26,16 a
24,82 ms. En el ensayo independiente con 96 aperturas de 48 cuentas por versión,
la mediana de llegada pasó de 18,18 a 18,39 ms. Las aperturas de gran amplitud
siguen necesitando una serie específica para separar el efecto del arranque.

El p99 de los intervalos durante el giro prolongado pasó de 16,73 a 16,87 ms.
En dos pruebas aisladas del servicio de ventanas, introducir 8 ms adicionales
entre las consultas mejoró el p95 de las esperas en la primera y lo empeoró en
la segunda. Aumentó el tiempo mediano del ciclo en ambas. La pausa se descartó.
Las pruebas de 49 sesiones válidas incluyeron 87 024 informes sin descartes
ni vencimientos en el motor. Se mantuvo el APK estable en el teléfono.
