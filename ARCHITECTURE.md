# Arquitectura de UwU Mouse

La aplicación separa el plano de control, los eventos físicos, el mapeo y la
inyección. Flutter controla juegos, perfiles, permisos y estado. Los movimientos
del mouse y contactos táctiles se procesan en los módulos nativos, sin pasar por
Dart ni por un canal de métodos en cada evento.

El inventario verificable está en [architecture/modules.json](architecture/modules.json).
`python tools/check_architecture.py` comprueba las dependencias Gradle, sus ciclos,
los límites de importación, la exclusión de aplicaciones de prueba y el prefijo
estable del contrato Binder. Requiere Python 3.9 o posterior, sin dependencias.

## Interfaz y plano de control

| Carpeta Flutter | Responsabilidad |
|---|---|
| `lib/app/` | Composición, aplicación y tema |
| `lib/application/ports/` | Puerto `MapperGateway` |
| `lib/application/models/` | Estado, comandos y modelos del plano de control |
| `lib/application/controllers/` | Coordinación de acciones explícitas, como iniciar un perfil |
| `lib/application/policies/` | Reglas de preparación de sesión |
| `lib/platform/android/` | Implementación `MethodChannelMapperGateway` |
| `lib/features/` | Pantallas de biblioteca, conexión, activación y ajustes |
| `lib/shared/widgets/` | Componentes visuales compartidos |

Las pantallas reciben `MapperGateway`; `UwUMouseApp` selecciona su implementación.
Una implementación distinta se inyecta en esa composición sin cambiar las
pantallas. El adaptador Android conserva el canal `dev.uwumouse/control.v1`, los
nombres de comandos y el protocolo 1 de los mapas de estado. Las features no
instancian `MethodChannel` ni importan el adaptador Android.

`ProfileLauncher` coordina una acción solicitada por el usuario y comprueba que
sigue vigente. Volver del segundo plano no debe reproducir una acción cancelada
ni restaurar teclas o botones mantenidos.

Inicio ofrece accesos compactos a Depuración inalámbrica y Mostrar sobre otras
apps, con estado real de Android y un indicador neutral mientras se desconoce.
Ajustes contiene Conexión y la selección persistente del estilo del cursor.
Conexión conserva el acceso a la configuración inalámbrica de Android y la
activación del motor cuando falta, sin presentar la captura como un interruptor
manual. Sus consultas no abren por sí solas una sesión.

## Módulos Android y dirección de dependencias

El inventario contiene **13 proyectos Gradle**: diez participan en el APK de
producción, dos son laboratorios independientes y uno es el host de validación.
Las flechas del siguiente DAG significan **depende de**. La lista completa y
exacta, incluido el host de validación, se comprueba contra Gradle.

```mermaid
flowchart TD
    App["app · composición ordinaria"] --> Core[mapper-core]
    App --> API[injection-api]
    App --> Host["backend-host · composición shell"]
    App --> Presentation[presentation]
    App --> Activation[activation-transport]
    Host --> API
    Host --> Core
    Host --> Worker[injection-runtime]
    Host --> CaptureAPI[capture-api]
    Host --> CaptureNative[capture-native]
    Host --> Windows[window-context]
    Worker --> API
    Worker --> Core
    CaptureNative --> CaptureAPI
    Presentation --> Core
    subgraph Separadas["Aplicaciones de prueba independientes"]
        Lab[inputlab]
        Probe[latencyprobe]
    end
```

| Módulo | Contenido y límite |
|---|---|
| `mapper-core` | Kotlin/JVM puro: motor, compositor multitáctil, perfiles, compilación/validación, almacenamiento de cola, políticas y modelos de recuperación/editor. Sin Android, Flutter, dispositivos o Binder. JSON se compila sin empaquetar otra implementación en Android. |
| `capture-api` | Contratos Kotlin de proveedor, dispositivos, eventos físicos, estado y lease. Sin tipos Android. |
| `capture-native` | Adaptador `ShellEvdevCapture` y lector C++/JNI evdev. Selección de dispositivos, reloj monotónico, exclusividad y terminación acotada. |
| `injection-api` | AIDL compartido: `IInjector`, `IBackendEvents` e `IPhysicalInputCallback`. No implementa lectura ni inyección. |
| `injection-runtime` | `InjectionWorkerMain`, `WorkerConnection` y consulta excepcional del estado táctil del dispatcher. Solo depende de core y API, sin captura ni descubrimiento de ventanas. |
| `window-context` | `WindowContextProvider`, caché shell de metadatos WMS y parser conservador. Sin lectura de vistas ni dependencia de accesibilidad. |
| `backend-host` | Raíz de composición privilegiada: `ShellMain`, `BackendIdentity`, `SupervisedInjector` y `NativeCaptureBroker`. Conecta captura, contexto, transporte, autorización y recuperación. |
| `presentation` | Editor, burbuja, controles y cursor. Consume modelos y puertos de presentación; no descubre servicios de captura, coordinadores o almacenes de la app. |
| `activation-transport` | Protocolo ADB local, claves, emparejamiento/TLS y su puente nativo. La app decide cuándo puede activarse el servicio. |
| `app` | Raíz de composición con UID ordinario: `MapperApplication`, Activity/canal, servicios Android, `NativeSessionHost`, coordinación de sesión/juego y adaptadores de persistencia. No depende directamente de las implementaciones físicas de captura o inyección. |

`inputlab` observa únicamente su propia ventana y tiene otra identidad Android.
`latencyprobe` es un experimento opcional de recepción/dibujo que compila el
recorder compartido por un sourceSet filtrado. Ninguna aplicación de prueba es
dependencia transitiva del APK de producción. El host de `android/platform-build`
también es de validación y no constituye un APK distribuible del mapeador.

## Contratos reemplazables

| Contrato | Implementación actual y punto de sustitución |
|---|---|
| `MapperGateway` | El adaptador Android se selecciona en `lib/app`. Conservar o versionar comandos y mapas de estado. |
| `SessionEnvironment` | El adaptador de `MapperRuntimeComposition` aporta backend, contexto, captura y admisión de frames. `SessionController` no descubre hosts ni registros concretos. |
| `SessionEvents` | La composición conecta cambios de sesión y solicitudes de editor con la presentación. Los diagnósticos de UI se ensamblan fuera del consumo de muestras. |
| `ProfileStorage` | `ProfileStore` aporta almacenamiento Android mediante `AtomicFile`. El motor consume perfiles preparados y no lee archivos por movimiento. |
| `CaptureProvider` | `ShellEvdevCapture`; el factory/adaptador del broker en `backend-host` conecta callbacks y estado nativo. Sustituir ese wiring y su dependencia sin cambiar UI o motor. |
| `IPhysicalInputCallback` | Entrega asíncrona de primitivas asociadas a una generación de captura, no objetos `MotionEvent` reciclables. |
| `IInjector` / `TouchFrame` | El supervisor adapta sesiones y frames a `WorkerConnection`. Un worker alternativo conserva el protocolo del transporte o cambia el adaptador dentro de la composición privilegiada. |
| `WindowContextProvider` | Caché `ShellWindowContextProvider`. Un reemplazo debe mantener frescura, propiedad, display y rechazo de metadatos incompletos. |
| `EditorPresentationHost` | La composición suministra admisión y marcos de ventanas separados de su representación visual. |
| `BubbleSettingsPort` | La app aporta la persistencia existente; la biblioteca visual solo lee y solicita guardar ajustes. |

La composición elige implementaciones concretas; los contratos no intentan ocultar
que el broker o el supervisor necesitan un adaptador para cada implementación.
No se deben añadir dependencias del motor a esos adaptadores para facilitar un
cambio particular.

## Composición y lógica de sesión en la app

`MapperApplication.attachBaseContext` enlaza `MapperRuntimeComposition` antes de
que se ejecuten providers, actividades o servicios. El enlace no abre dispositivos,
no inicia una sesión y no restaura entradas mantenidas. La misma composición
puede solicitar el enlace repetidas veces; una identidad diferente no puede
sustituir los puertos de una sesión viva dentro del proceso.

`SessionController` conserva el ciclo de vida, el worker y la cola del motor.
Consume `SessionEnvironment` para las capacidades externas y `SessionEvents`
para notificar cambios; ya no importa `NativeSessionHost`, `GameCoordinator`,
`BackendRegistry` ni `MainActivity`. El checker protege también ese límite de
fuentes, además del DAG de módulos. La admisión de inyección sigue consultando
el guard del contexto almacenado; no se añaden mapas de diagnóstico por movimiento.

El backend Binder permanece en `BackendRegistry` y la autorización de su provider
en `BackendProvider`. Las operaciones explícitas de juego están en `GameCommands`
y su arnés de diagnóstico shell en `GameDiagnostics`; ese arnés conserva la
comprobación de UID del provider antes de limpiar la identidad del llamador.
El detalle de paquetes y orden de inicio está en [android/app/README.md](android/app/README.md).

## Recorrido de entrada y procesos

```mermaid
flowchart LR
    Device["Dispositivo externo USB/Bluetooth"] --> Native["capture-native · evdev/JNI"]
    Native --> Broker["NativeCaptureBroker · shell UID 2000"]
    Broker --> Callback["IPhysicalInputCallback · captureId"]
    Callback --> Session["NativeSessionHost / SessionController · app"]
    Session --> Engine["mapper-core · perfil preparado"]
    Engine --> Touch[TouchFrame]
    Touch --> Binder[IInjector]
    Binder --> Supervisor["SupervisedInjector · shell"]
    Supervisor --> Pipe["WorkerConnection · pipe acotado"]
    Pipe --> Worker["InjectionWorkerMain · proceso aislado"]
    Worker --> Android["Android · UID y display autorizados"]
```

El proveedor y el broker no interpretan el perfil de un juego. El motor no abre
descriptores, el worker no conoce el mouse y la interfaz no recibe muestras
físicas. El compositor conserva un único flujo multitáctil y su journal registra
lo que pudo haberse entregado, incluso cuando se pierde una respuesta.

El lector evdev y su watchdog trabajan en hilos propios. El callback Binder de
captura es `oneway`; `NativeSessionHost` publica el trabajo en el hilo principal
y `InputQueue` lo serializa en el worker del motor. Los lotes reducen cruces
JNI/Binder y entradas de cola sin mezclar los bordes de teclas o botones. La
inyección continúa esperando su ACK de forma ordenada: el journal debe distinguir
lo confirmado de una entrega ambigua antes de continuar o cancelar el stream.
La presentación de vistas permanece en el hilo principal de Android. Esta
separación no significa que todas las operaciones sean asíncronas.

La captura nativa se ejecuta con la identidad shell ya autorizada mediante ADB;
el UID ordinario de la app no obtiene acceso directo a `/dev/input`. La autoridad
del provider autentica el registro del backend. Sus métodos Binder autentican al
UID de la aplicación antes de realizar operaciones privilegiadas.

## Inicio, propiedad y cierre

1. La app verifica capacidad nativa, permiso de superposición, destino, display,
   calibración y liberación anterior antes de armar la sesión.
2. El contexto shell debe estar vigente y contener una ventana de aplicación del
   paquete y UID esperados. Se rechazan foco ajeno, geometría inválida o una ventana
   superior que cubra el destino. La inyección conserva su comprobación de foco y
   destino independiente del parser de ventanas.
3. El broker selecciona dispositivos externos admitidos por identidad/capacidades.
   No captura la pantalla táctil ni presupone que el primer `eventN` es el mouse.
   El inicio exige una base de botones/teclas liberada.
   La selección automática admite todos los nodos de mouse relativo externos,
   incluidos los que publica un teclado compuesto. Sus botones se combinan para
   que un movimiento o UP de otro nodo no libere un botón mantenido. Un path de
   mouse explícito conserva la selección individual. El inventario de diagnóstico
   se actualiza al adquirir, sin consultar dispositivos por cada muestra.
4. El lector obtiene exclusividad mediante `EVIOCGRAB`: leer evdev sin ese grab no
   suprimiría la entrada original. Si falla una adquisición, se liberan las ya
   obtenidas. Los eventos se agrupan por `SYN_REPORT` y conservan CLOCK_MONOTONIC.
5. La app renueva la captura. El contrato acepta leases de 250–2000 ms, con 1500 ms
   por defecto. Pérdida del consumidor, caducidad, retirada del dispositivo,
   `SYN_DROPPED` o pérdida de contexto terminan la propiedad y exigen una sesión
   nueva; no se reconstruyen acciones mantenidas.
6. El cierre coordina devolución de dispositivos, liberación de teclas reenviadas
   y finalización/cancelación de contactos. Un ACK ambiguo o liberación no verificada
   mantiene el bloqueo correspondiente; no se presenta como una liberación segura.

Flutter presenta **Cerrar sesión** dentro de la tarjeta de sesión de Inicio
mientras existe una sesión activa, pausada, bloqueada o en proceso de cierre;
la acción se oculta al quedar ociosa. Sigue siendo independiente de otras
operaciones de interfaz: invalida solicitudes de juego/editor aún pendientes y
descarta lecturas de estado anteriores a la solicitud. `GameCoordinator.stop`
solicita primero el cierre nativo; los errores de limpieza de una ventana no
impiden solicitarlo ni intentar limpiar las demás. La validación del botón
persistente en Inicio/Ajustes registrada más adelante es histórica y corresponde
a la interfaz anterior.

La lectura de estado del backend que solicita Flutter se realiza fuera del hilo
principal. Una recuperación que ocupe el guardián no debe impedir que la Activity
atienda el botón de cierre. La composición de diagnósticos de presentación sigue
en main y las respuestas de otra generación o sesión se descartan.

Un guardián superviviente puede reconciliar una secuencia sustituida por entrada
física, incluido un `POINTER_UP` rechazado, sólo tras detener captura, confirmar
la terminación de todos sus workers y observar un dispatcher global sin contactos
pulsados. Se comparan SID, destino, dimensiones, política y candidatos del mismo
diario antes de cerrarlo. Esta prueba no equivale a un CANCEL admitido ni a una
recepción verificada por el juego. Un snapshot desconocido o un dedo mantenido
conserva el bloqueo; no se crean inyectores después de fallar esa vía terminal.

La salida del juego se distingue de la pérdida de foco mediante metadata de tareas
globales. Sólo se acepta ausencia tras haber observado la tarea, sin ventana ni
foco del juego, durante al menos dos segundos en snapshots nuevos y válidos. La
enumeración ocurre como máximo una vez por segundo fuera del foco del juego;
listas truncadas, tareas opacas y falta de permisos no prueban ausencia. La
preparación, edición, transiciones y pantallas apagadas suspenden esa decisión.
No se usa esta metadata para autorizar inyección ni se añade trabajo por muestra.

La revisión de cierres del 9 de noviembre de 2026 aprobó **889 pruebas JVM**,
**94 pruebas Flutter**, análisis, lint y APK release. Se observó en el teléfono un
`POINTER_UP` rechazado con dos contactos retenidos en el diario y sólo hover en
Android; su forma anónima y las barreras de reconciliación quedan cubiertas por
pruebas. La enumeración real de tareas confirmó que el juego minimizado seguía
ejecutándose. Se verificaron el botón principal en Inicio/Ajustes, el cierre
idempotente sin contactos y la conservación exacta de los perfiles al actualizar.
La mezcla física de dedos y ratón y la salida real del juego durante una partida
requieren todavía su ensayo de uso; las pruebas y la consulta de metadata tienen
ese alcance separado.

Las teclas no asignadas también quedan suprimidas por un grab de teclado. Por eso
la app las reenvía explícitamente mediante `forwardKey`, restringido a la captura
activa y al destino autorizado. El backend conserva sus DOWN para emparejar UP y
tratar la liberación. No existe un reenvío genérico libre hacia otras apps.

En cursor, el reenvío de nuevas teclas ordinarias está apagado hasta activar
Teclado explícitamente desde la burbuja. Ocultar el cursor, cambiar su propietario
o perder el contexto apaga esa elección. Los UP de teclas ya reenviadas conservan
su propietario, y los atajos de sesión se procesan antes del bloqueo de texto.
La pausa del propio menú conserva la elección durante el mismo ciclo de cursor.

Evdev no incorpora un display Android en cada muestra. `displayId` es el destino
explícitamente admitido y propiedad de la sesión, no un dato deducido del nombre
del mouse, de `eventN` o de sus coordenadas. Esto requiere nuevas pruebas físicas
para cada configuración de varias pantallas.

La detección admite capacidades de mouse relativo y botones en interfaces
separadas, teclados compactos, pads numéricos y controles multimedia externos.
Conserva las exclusiones de entradas internas, multitáctiles, gamepads y nodos
que sólo anuncian encendido/suspensión. Las huellas incluyen identidad y
capacidades para rechazar la reutilización de un nodo por otro dispositivo.
`LinuxKeyMap` prepara tablas por minor evdev al configurar la captura: busca
layouts instalados de vendor/product y nombre saneado en directorios del sistema,
con Generic como fallback. La consulta de una tecla no hace I/O. Los códigos no
resueltos se omiten y cuentan, sin inventar una tecla ni pausar todo el mapeador.
No implementa todos los HID usages, key character maps o políticas de layouts de
Android, por lo que no garantiza todos los idiomas o firmwares.

## Frecuencia de captura, muestras y entrega del motor

`camera.updateRateHz` conserva su campo y formato de perfil, pero ahora configura
`CaptureRequest.mouseRateHz` en el lector nativo. El control ofrece 100, 125, 250,
500 y 1000 Hz, además de Libre (`0`). El valor limita la cadencia de lotes que
llegan al motor. Cada lote conserva las muestras originales y el compositor puede
agrupar varios lotes en un MOVE. Las frecuencias de perfil anteriores 60, 90, 120,
144 y 240 Hz siguen siendo válidas hasta una edición explícita.

El C++ reúne el movimiento en un lote global, antes de JNI/Binder, con hasta 256
muestras que conservan identidad, deltas y timestamp monotónico originales. Un
plazo monotónico y `ppoll` permiten entregar el último movimiento sin un ticker
permanente. Libre no introduce espera de frecuencia; entrega el trabajo disponible
al acabar cada lectura acotada. Un lote de una sola muestra puede usar el callback
escalar. Las teclas y los bordes de botones vacían primero el movimiento pendiente
y se entregan inmediatamente, por lo que pueden producir entregas adicionales al
límite de movimiento. El cambio de límite despierta el lector sin reabrir nodos
ni restaurar botones mantenidos.

La cola conserva lotes originales en `RawMouseMotionBatch`, sin convertirlos en
un solo delta antes de `PrecisionAimFilter`. Cada X y timestamp originales pasan
por el filtro. La cámara continua puede sumar después del filtro; la cámara por
región integra cada muestra para conservar límites, inversiones y clamps de
disparo. `TouchComposer.beginMoveBatch/endMoveBatch` aplaza únicamente MOVE
redundantes durante un drenaje y puede abarcar varias entradas escalares o de
lotes. Se vacía al terminar el drenaje y antes de teclas, botones y cambios de
modo; BEGIN/END/handoff también vacían antes de cambiar contactos.

En la cámara física de Free Fire, una inversión pronunciada dentro del drenaje
puede conservar el punto de giro con un MOVE adicional antes de incorporar la
muestra de retorno. El límite es un punto adicional por drenaje. El motor conserva
los contactos y el orden de sus bordes, e incrementa `cameraTurnCheckpoints` al
confirmar la entrega del punto de giro.

El punto de giro debe quedar al menos a 2 píxeles del último envío. Si la
dirección cambia al menos 120 grados, el compositor acumula los pasos de vuelta
consecutivos hasta que juntos recorran 0,25 píxeles. Así conserva el extremo
original incluso cuando cada paso de vuelta es menor que ese umbral. Una
oscilación aislada no basta para publicar un MOVE extra. Si cambia de nuevo la
dirección de la cámara o se vacía el lote, el extremo pendiente deja de ser
candidato. Mover el joystick dentro del mismo lote conserva el extremo de la
cámara y el último desplazamiento del joystick.

Para medir esta política en el receptor independiente, `labMapped` acepta
`--extra mirrorCamera:b:true` con un perfil guardado de Free Fire seleccionado.
El diagnóstico usa la curva continua del perfil y conserva el destino, la
ventana y el UID de InputLab. La opción está desactivada por defecto. El ensayo
de contacto mantenido con `hold` conserva su comportamiento anterior.

`discardMoveBatch` revierte sólo posiciones pendientes que no entraron al sink.
Una posición intentada con ACK ambiguo conserva sus coordenadas nuevas como
candidato de cancelación. CANCEL, pérdida de contexto o cambio de generación
descartan movimiento pendiente y no lo reproducen después. Los snapshots y
frames publicados siguen separados del almacenamiento mutable privado.

La mira precisa sólo actúa sobre X durante el disparo físico M1 reconocido.
Clasifica velocidad de las muestras originales en unidades relativas/segundo:
hasta 250 conserva una ganancia de 0,60 durante todo el movimiento fino y desde
1000 deja pasar la muestra exactamente. La transición intermedia es continua;
la estimación de velocidad usa 14 ms y no almacena desplazamiento ni añade una
espera. Al bajar de velocidad responde inmediatamente. Se conserva el timestamp
después de un flick para evitar alternar el intervalo nominal y el real en un
mouse rápido. Y no cambia. Los umbrales describen unidades de entrada, no una
distancia física calibrada para cualquier DPI. Se reutiliza el coeficiente
exponencial exacto para intervalos repetidos.

Las explicaciones de los ajustes se publican desde un `?` en su misma fila. La
ayuda se representa dentro de la superposición existente, con hover del cursor
propio en menús y hover normal en el editor, además de pulsación táctil. No crea
otra ventana para cada tooltip. El alcance de las mediciones y las comprobaciones
está en Frecuencia y rendimiento (informe local no distribuido).

## Cámara: Región suave de UwU Mouse

`smooth` es la única política de cámara para perfiles de juego; no hay selector.
La implementación actual se organiza en `UwUCameraController` y `UwUCameraPolicy`,
con el binding `uwuCameraPolicy` y el diagnóstico `uwuCameraKind`. El diseño de
esta política tomó como referencia un análisis previo de comportamiento de otra
aplicación, con ajustes para conservar fracciones y reducir la dependencia de la
agrupación de entradas.
Desde 0.3.6 integra la curva horizontal de forma reversible, en lugar de aplicar
una aproximación de Euler independiente a cada muestra.
Los perfiles nuevos usan sensibilidad X/Y de **0,70** y captura a **250 Hz**. El
editor conserva el rango completo de **0,01 a 20,00** en ambos ejes y permite
afinarlo en pasos de **0,01**.
Los tags antiguos `bounded` y `continuous` siguen siendo legibles en documentos,
pero el compilador siempre prepara `smooth`; editar y guardar lo persiste, y
Cancelar conserva el documento original. El schema 9 admite el booleano
opcional `camera.customRegion`, con `false` cuando falta. Las opciones de captura
incorporan 125 y 250 Hz y mantienen la compatibilidad con las frecuencias previas.

La política depende del paquete del juego:

- En juegos ordinarios, el área predeterminada es el área calibrada con un margen
  de 50 píxeles. `customRegion=true` usa el rectángulo de cámara configurado. El
  contacto arranca desde el ancla configurada. Se integra la primera muestra
  física después de confirmar el DOWN, siempre que su destino esté dentro del
  área. Una muestra inicial que saldría del área deja el dedo en el ancla para
  evitar una pulsación accidental. El primer paso sintético solo crea el contacto.
  Salir del área durante el gesto retira el dedo en el punto propuesto y el
  reinicio espera al menos 15 ms. El temporizador solo inicia el nuevo contacto.
  Durante esa espera se acumulan los desplazamientos físicos consecutivos en la
  misma dirección. Se incluyen una sola vez en el siguiente movimiento físico
  compatible si la última muestra retenida tiene menos de 15 ms y el destino
  combinado sigue dentro del área. Invertir el movimiento, parar, reiniciar el
  modo o recibir un paso sintético descarta el acumulado. La retirada por
  quietud sigue tras 700 ms sin movimiento, con comprobaciones cada 350 ms.
- En paquetes que contienen `com.dts.freefire` o `com.garena.game.ffi`, se utiliza
  su política específica de Free Fire: contacto continuo, ancla fija y límites
  finitos de coordenadas **±666 666**. No reinicia al cruzar el área ni durante
  quietud. La primera muestra se consume después de confirmar el DOWN, también
  al volver de Suspender. Si una muestra agota el recorrido, retira únicamente el contacto de
  cámara desde su última posición, lo inicia en el ancla y consume la muestra
  actual; los demás dedos se conservan. Cada transición requiere su ACK y un
  fallo detiene la secuencia. Una muestra individual que exceda todo el recorrido
  se recorta sin almacenar el exceso.
  La ganancia local horizontal es
  `2 * (.98 / (5.6 * r * r + 1) + .02)`,
  donde `r = abs(anclaX - contactoXActual) / max(anchoÁreaJuego, altoÁreaJuego)`.
  Se acumula la entrada con suma compensada en el dominio de la integral inversa
  de esa ganancia y se resuelve la posición con iteraciones acotadas. Esto evita
  el residuo de una pareja de entradas opuestas y la dependencia de su partición,
  conservando la curva local; los flicks grandes cambian respecto de Euler.
  En la inversión de la integral se puede terminar tras el paso de Newton
  cuando la posición normalizada es de hasta cuatro unidades en valor absoluto
  y 64 veces el cuadrado del paso no supera la tolerancia. La segunda derivada
  de la integral está acotada por seis. El error residual en aritmética exacta
  es como máximo tres veces el cuadrado del paso. El atajo requiere un candidato
  estrictamente dentro del intervalo. El resto conserva la verificación iterativa.
  El eje Y conserva su ganancia lineal. La región personalizada no interviene en
  esta política. Se conserva la lectura de perfiles guardados con la opción de
  compensación alternativa. Al guardarlos de nuevo, se omite dicho ajuste.

La sensibilidad X/Y sigue siendo independiente. `precisionAim` se aplica mientras
el M1 físico reconocido está mantenido, antes de compensación y sensibilidad.
El filtro y la curva consumen las muestras originales y sus tiempos; sólo la
entrega de MOVE se agrupa, con barreras en botones, teclas y bordes de contacto.
Las coordenadas internas se acumulan en `Double` y se convierten a `Float` para
Android. Esto conserva desplazamientos fraccionarios cuando crecen las coordenadas.
El ancla fija evita variación entre gestos. Las pruebas comparan distintos tamaños
de lote, movimientos pequeños a coordenadas grandes y ventanas iguales sobre
displays diferentes. No acreditan los mismos cm/360 entre resoluciones o DPI.
Los controles y las liberaciones conservan destino, propiedad y recuperación del
inyector de UwU; el lector nativo y el backend siguen siendo propios.

Los escalares de movimiento puro y los lotes comparten la admisión directa
Binder→worker. Una tecla, botón, rueda, cambio de fuente o callback pendiente en
main conserva la barrera de orden; la generación y el modo se revalidan al
consumir. La ruta escalar no construye arrays. El consumidor puede unir hasta
256 muestras contiguas del mismo modo/generación, copiándolas una sola vez y
aplicando filtro y compensación individualmente antes de agrupar MOVE.

La cámara de UwU Mouse compara el tiempo físico original con `System.nanoTime()`
(`CLOCK_MONOTONIC`, igual que la captura nativa), con un presupuesto de 100 ms.
Las muestras antiguas o futuras inválidas se descartan antes del filtro; las
recientes se conservan. Se limpia el historial de precisión conservando M1.
No se descartan teclas, botones ni liberaciones. `cameraMotionFreshness` publica
un ring acotado de edades, máximo observado y contadores de descartes. Esta edad
termina en el motor, antes de inyección y presentación; no es latencia hasta imagen.

Estas mejoras están en el núcleo compartido, sin condiciones de fabricante o
DeX. Las regresiones comparan teléfono y display externo a 1080×2400, 1920×1080
y 2560×1440: mismos deltas y tiempos, misma compensación y estado del filtro.
No sustituyen la comprobación física de cada dispositivo. `Suspender` usa la
transición temporal a cursor; al entrar se liberan contactos y al regresar se
inician cámara y filtro desde cero. Conserva sensibilidad y orientación del juego.
Si el cursor ya era el modo base, mantener/soltar no fuerza otra transición.

La primera integración de esta política pasó con **753 pruebas JVM registradas**, cero
fallos, compilación del host y revisión de **129 clases** para ABI JSON. También
pasaron **68 pruebas Flutter** y el análisis Flutter. El APK de desarrollo
`62715C…`, de **72 113 153 bytes**, se instaló como **UwU Mouse Native Preview**
en el SM-S908U. La firma local difiere de la app original, por lo que la
instalación es paralela. Se importó el perfil seleccionado y se eligió `smooth`,
conservando X 0,50, Y 1,80, 500 Hz y los controles. La comparación de documentos
confirma que el perfil original permanece intacto; el motor nuevo responde como
UID shell, con captura disponible, sesión detenida y cero contactos. Esto acredita
instalación y configuración; la valoración física del juego está pendiente.

El refinamiento posterior pasó **758 pruebas JVM registradas**, **68 Flutter**,
análisis Flutter y la revisión JSON de **129 clases**, sin fallos. El APK
`4E8B09…`, de **72 112 865 bytes**, actualizó Native Preview conservando exactamente
el documento de perfiles existente antes de instalar. Su SHA-256 coincide con
el `base.apk` del dispositivo. El perfil seleccionado conserva X 0,50, Y 1,00,
100 Hz y `precisionAim=false`; el filtro vuelve a estar disponible y se aplica
al activarlo en Disparo M1. La sesión quedó detenida, sin contactos pendientes,
con backend UID 2000 y captura disponibles. La prueba física de este refinamiento
sigue pendiente.

El ajuste de precisión sostenida pasó **762 pruebas JVM registradas** y **68
Flutter**, con análisis y guard JSON correctos. Las pruebas nuevas cubren la
ganancia fina mantenida, velocidad equivalente a distintas cadencias, ausencia
de alternancia temporal tras flicks, teléfono/display externo y el reinicio por
Suspender. El APK `1E5492…` se instaló y su hash coincide con el del dispositivo.
El documento de perfiles se conservó exactamente: el perfil seleccionado mantiene
Mira precisa activada, X 0,55, Y 1,20, 100 Hz y Suspender en M5. El motor confirma
la nueva ganancia fina de 0,60, con sesión detenida y cero contactos pendientes.
La valoración física de este ajuste sigue pendiente.

Los resultados de cámara anteriores que figuran en Validación y referencias son
históricos; sus números de pruebas y aceptaciones no validan esta nueva política.

## Resolución personalizada de Sistema

El panel Sistema de la burbuja contiene un switch, ancho, alto, Aplicar cambios
y Restablecer. Los campos se muestran bloqueados al apagar el switch. Sistema
libera la captura física y el menú habilita el foco solo mientras se editan,
para que el teclado llegue al EditText. Conserva la pantalla explícita y la
rotación que tenía el juego antes de enfocar los campos. Las dimensiones se
convierten a coordenadas naturales; no se fuerza rotación, densidad ni modo físico.
En duplicación HDMI cambia el tamaño lógico de la fuente que ejecuta el juego,
lo que puede afectar también al teléfono. Un monitor externo no se identifica
automáticamente como una fuente duplicada.

La retención del panel durante el teclado y el cambio de tamaño usa metadatos
reales y recientes de su pantalla. Un ancla anterior puede conservar sólo la
presentación del formulario con tarea y foco verificados; no reemplaza la ventana,
los límites ni la confirmación del destino para inyectar. Se retira cuando deja de
comprobarse el contexto del juego, se bloquea o desconecta su pantalla, o aparece
una ventana ajena que lo cubre.

El análisis local previo de una aplicación de referencia mostró operaciones
`wm size ancho×alto` y, por separado, `wm density`, globales para la pantalla
predeterminada. Esa observación corresponde únicamente al APK examinado.
UwU Mouse implementa el cambio mediante WMS sobre una pantalla explícita, con un
contrato Binder limitado y capacidad opcional, sin aceptar comandos arbitrarios.

El controlador de la app cancela preparaciones pendientes, bloquea rearmados,
termina el stream y retira las dos fuentes de captura. El supervisor vuelve a
comprobar el diario, teclas y captura; reserva el cambio bajo su monitor y realiza
WMS/persistencia fuera de él. Los valores permitidos son 500–8192 por lado,
sujetos a los límites reales de Android. Un retorno `void` de WMS no acredita
aplicación: se lee el tamaño efectivo y se revierte si no coincide.

El diario privado del shell registra antes de modificar: identidad de pantalla,
tamaño base previo, presencia de override y tamaño propio esperado. Restaurar
conserva un override anterior y no borra un cambio ajeno posterior. Un ID
reutilizado nunca sustituye a la identidad original. La recuperación pendiente
se intenta antes de publicar el motor sólo después de verificar que terminaron
los productores anteriores y que el dispatcher no conserva contactos. Un diario
nuevo vacío no sustituye esa prueba; si no puede completarse, se conserva el
registro para reintentar. Las operaciones posteriores exigen cierre de entradas.
Una restauración parcial conserva el antes y el tamaño observado como propios,
o vuelve al tamaño propio anterior, para permitir reintentos sin borrar el registro.
La propiedad pertenece al Binder del proceso de la app, no al
panel del formulario. El cierre del propietario o del motor solicita restaurar
cuando sea seguro; no se cambia geometría sobre contactos sin liberar.

La operación es fría, con IO serializado, trabajo pendiente acotado y workers que
expiran tras reposo. No hay sondeo de resolución por frame. Se invalida la caché
de geometría y la admisión previa; los perfiles guardados se conservan y no se
reanudan acciones automáticamente. La nueva prueba de framework utiliza dos
pantallas virtuales propias y comprueba cambio/restauración de una sin modificar
la principal ni la otra virtual.

## Contexto de ventanas y presentación

### Current window and focus transitions (0.3.10)

The coordinator pauses and verifies contact release when an active game loses
focus or changes its window frame. Returning to the same admitted game window
for at least 600 ms permits a fresh start in neutral cursor mode, with at most
three attempts driven by existing context observations. A system-cursor handoff
requires an actual departure or frame change before recapture. No held keys,
buttons, repeat loops or camera contacts are restored. Explicit pause/closure,
editing, menus, locking, display loss and backend replacement cancel the return;
an atomic manual-pause epoch check also blocks late asynchronous rearming.

`RuntimeProfileGeometry` projects the saved calibrated area into the current
verified window in RAM, preserving the saved source and phone/external scope.
Every resize starts from that source and the normal compiler validates the
result. Window bounds do not establish a game's internal HUD layout; a changed
HUD may still require editing or recalibration.

Optional keyboard-only capture selects independent keyboard nodes and skips
combined mouse/keyboard nodes, since `EVIOCGRAB` owns the entire node. With no
safe keyboard-only node, Android keeps the mouse and the bubble remains usable;
keyboard shortcuts may be unavailable. This capability failure suppresses
repeated optional requests until external input inventory changes, without
preventing full capture for mapping. These paths share the same implementation
across supported Android versions rather than selecting a Samsung model.

El provider de contexto tiene un worker de 250 ms y una antigüedad máxima de 750 ms.
Los dumps `windows` y `displays` comparten un plazo de 500 ms y 4 MiB; los errores,
datos incompletos o ausencia de foco verificable producen `valid=false` y lista
vacía. `snapshot()` no realiza IO. Una lease de demanda de tres segundos suspende
los dumps cuando no quedan consumidores. La primera petición tras reposo debe
esperar un contexto nuevo antes de habilitar entrada.

En la ruta síncrona por `memfd`, el lector de `WindowDumpBuffer` reutiliza
hasta 512 KiB de bytes y 512 Ki unidades UTF-16 por instancia. El indicador
de operación activa protege el lector hasta que termina el trabajo, incluso
si el consumidor agota el plazo. Los documentos mayores usan almacenamiento
temporal dentro del mismo límite de consulta. La decodificación rechaza UTF-8
inválido en cualquier punto del documento y limpia los dos tramos usados al
terminar, incluso tras un error. La ruta por pipe conserva su lector propio.

`DumpCompletion` publica cada consulta únicamente después de terminar el lector
del pipe y el escritor Binder, y de liberar el indicador de operación activa.
La aceptación del escritor se comprueba tras esa barrera; un contador de tareas
en cero no basta para permitir el siguiente dump. Las regresiones fuerzan ese
orden entre hilos, la llegada del texto antes de la aceptación y el caso de una
operación ya completada cuyo plazo venció. Se conservan los límites de tiempo,
frescura y foco; las lecturas fallidas distinguen `dump_windows_unavailable` de
`dump_displays_unavailable`.

WMS es texto de implementación OEM, no una API estable ni una transacción atómica.
Se conservan únicamente paquete, UID, hashes locales, tipos, foco, orden y marcos.
Los títulos, vistas y dumps completos no se publican. Un marco de ventana no prueba
su área interna de contenido; se marca explícitamente cuando ambas coinciden por
falta de información verificable.

En inventarios de al menos 65 536 caracteres, `WindowDumpParser` puede omitir
el historial de diagnóstico al evaluar las expresiones regulares. Antes de
acortar el texto verifica el límite de tamaño sobre la entrada completa y
busca en todo el sufijo los marcadores `mGlobalConfiguration=` y
`mTopFocusedDisplayId=`. Si reaparece cualquiera, conserva el texto completo
para que las reglas de unicidad y de inicio de línea resuelvan el caso. El corte
conserva la línea entera de pantalla enfocada. La consulta independiente de
pantallas, la comprobación de foco por evento y los plazos permanecen iguales.

Todas las superposiciones de producción usan `TYPE_APPLICATION_OVERLAY` y el
permiso estándar `SYSTEM_ALERT_WINDOW`, tanto en el teléfono como en pantallas
externas. Las capas pasivas respetan su presupuesto combinado de opacidad. Editor,
menú, HUD y cursor dependen de `Context` y puertos; no de `AccessibilityService`.
El manifiesto de producción no declara un servicio de accesibilidad.

## Datos físicos y compatibilidad del protocolo

`PhysicalInputFrame` distingue `MOUSE` y `KEY`. Sus campos son:

- `eventTimeNanos`: origen monotónico del kernel, conservado separado de tiempos
  sintéticos o de recepción.
- `deviceId` y `devicePath`: identidad del nodo evdev, distinta del identificador
  `android.view.InputDevice`.
- `relX`, `relY`, `wheel`, `horizontalWheel`, `buttonState`: deltas y máscara de
  botones, sin perfil ni geometría del juego en el proveedor.
- `keyScanCode`, `keyDown`, `keyRepeat`: códigos Linux y bordes físicos; el adaptador
  de la app resuelve los códigos Android necesarios.

`CaptureRequest` contiene `targetPackage`, `displayId`, `mousePath`,
`keyboardPaths`, `leaseDurationMs`, `captureMouse`, `captureKeyboard` y
`mouseRateHz`.
`CaptureDevice` identifica `path`, `name`, `deviceId`, `bus`, `vendorId`,
`productId`, capacidades `mouse`/`keyboard`, teclas, ejes, botones, identidad
física/única y `initialButtons`.
`CaptureStatus` contiene `providerId`, estado `STOPPED/RUNNING/LOST`, `captureId`,
`leaseExpiresMonotonicNanos`, `devices`, `reason`, `targetPackage` y `displayId`.
Los callbacks Binder llevan el `captureId` opaco del broker;
un callback antiguo no pertenece a una sesión nueva. El ID interno del lector se
mantiene separado cuando aparece en diagnóstico.

`PhysicalMouseBatch` / `IPhysicalInputCallback.onMotionBatch` conservan arrays de
timestamps, IDs/path y deltas originales, con rueda y estado combinado de botones.
Los callbacks también conservan `onFrame` para bordes y entregas escalares y
`onCaptureLost` para pérdidas: son tres métodos, con los dos iniciales intactos.
El estado nativo distingue muestras leídas, entregadas, descartadas y pendientes,
paquetes, lecturas, barreras y el límite solicitado/aplicado.

Desde 0.3.4 la aplicación usa `dev.uwumouse.app` y los módulos usan el espacio de
nombres de UwU Mouse. El archivo `profiles-v1.json`, el esquema 9 de perfiles y
el protocolo backend 4 conservan sus formatos; las opciones del bucle se añaden
como campos opcionales con valores predeterminados compatibles. Cambiar el
applicationId no migra el almacenamiento ni los permisos de otra instalación:
la primera actualización requiere [exportar e importar los perfiles](docs/MIGRACION_0_3_4.md).
La retirada del antiguo servicio de accesibilidad es deliberada.

Las primeras **15 transacciones de `IInjector` mantienen orden, tipos y direcciones**.
Los métodos nuevos se agregan al final: captura, renovación, parada, estado,
contexto, teclas y notificaciones. El checker permite ese crecimiento y rechaza
insertar, quitar o cambiar una transacción del prefijo existente.
El contrato actual tiene **35 métodos `IInjector`**. Las ampliaciones incluyen
captura con límite de frecuencia, reemplazo de cámara, cursor visual, estilo,
muestreo de FPS y ventanas pasivas de estado. Las capacidades correspondientes
se comprueban antes de usar un backend anterior; compartir el número de protocolo
no demuestra que todos los métodos opcionales estén disponibles.

El protocolo 4 por sí solo no demuestra que un backend antiguo tenga captura
nativa. `captureReady` exige la capacidad anunciada por el backend; la ausencia
del campo implica `false`. Flutter usa `captureReady`, `captureBackend` y
`captureError`, además de `overlayPermission`. El campo histórico `accessibility`
se conserva en el estado como `false` y no habilita controles. Estar preparado no
demuestra que un dispositivo concreto pueda adquirirse ni que el juego ya recibió
un gesto; esas verificaciones ocurren al iniciar y en las pruebas físicas.

## Validación y referencias

El checker estático se ejecuta con:

```sh
python tools/check_architecture.py
python tools/check_architecture.py --json
```

`scripts/Check-Architecture.ps1` compila los módulos y la composición de app con un
host Android independiente del plugin Flutter. La pasada inicial de esta
reestructuración reportó **500 pruebas JVM aprobadas**, sin fallos ni errores.
La verificación Flutter separada aprobó **59 pruebas**. El lector nativo se compiló
para cuatro ABI y la vista previa arrancó anunciando `captureReady=true`. Esas
comprobaciones de compilación/capacidad e inicio se complementaron con las pruebas
de dispositivo descritas a continuación; no acreditan todos los juegos o DeX.
El host de validación tampoco sustituye el build completo con Flutter fijado,
empaquetado, firma y pruebas de dispositivo.

La ruta nativa se validó en el teléfono con teclado y ratón **físicos**, sin
servicio de accesibilidad. En una misma captura y observación de InputLab, el
mapeador recibió 12 347 eventos de mouse y 565 de teclado, incluidos 12 085
movimientos relativos, y registró 12 857 inyecciones. El receptor independiente
registró 3311 callbacks táctiles, cero errores de secuencia y ninguna fuga de
mouse ni WASD asignado durante esa observación. Las teclas sin asignación se
reenviaron deliberadamente. Al detener, quedaron cero contactos y ninguna
liberación de teclas sin verificar. Estos contadores miden etapas distintas y
no implican una correspondencia de uno a uno entre eventos y callbacks Android.

La corrección posterior para DeX incorpora 16 pruebas de selección y botones de
dispositivos compuestos y diez de entrega de cámara, para **526 pruebas JVM** en
total. En cámara continua sin límite de frecuencia, cada drenaje del worker
agrupa después del filtro de precisión hasta ocho entradas dentro de ocho ms de
sus timestamps de origen. El drenaje entrega al terminar, sin temporizador ni
cambio de frecuencia del perfil. Teclas, botones y cambios de modo vacían antes
el movimiento; pausa, pérdida de contexto o cambio de generación lo descartan.
Se mantiene una única tarea de drenaje durante la entrega síncrona. Las cámaras
por región, el laboratorio y las frecuencias explícitas conservan sus políticas.

El cursor propio también puede pertenecer al menú de controles con el juego
pausado. Esa captura sólo despacha a widgets propios, conserva DOWN/UP y arrastre,
agrupa los MOVE de widgets por frame y descarta clics fuera de la interfaz o sobre
ventanas que la cubren. El editor conserva la entrada normal de Android. La
presentación del puntero tiene propietarios separados de sesión y captura:
cerrar la inyección no devuelve el puntero del sistema mientras un menú conserva
el mouse. Las pérdidas se correlacionan por ID de captura para no afectar a un
reemplazo. En esa etapa, nueve pruebas adicionales llevaron el total a **535 pruebas JVM**.

La mejora posterior de frecuencia/compatibilidad y mira precisa aprobó **571
pruebas JVM**, **59 pruebas Flutter** con análisis sin errores y **12
comprobaciones C++**. El guard JSON revisó **113 clases**. En una medición física
del lector a 100 Hz se observaron 480 muestras originales/s y 96,26 entregas/s;
al terminar, las 40 760 muestras originales estaban entregadas, sin pendientes
ni descartes. El límite previo Libre se restauró sin modificar perfiles. Esa
medición corresponde al APK de prueba del lector. El APK final ya está instalado;
los perfiles y la selección del preview y del APK original coinciden antes y
después de la actualización. El editor permaneció abierto más de 30 segundos,
sin contactos, captura o error de metadatos y con presentación autorizada. El
usuario confirmó el selector 100/500/1000/Libre, hover de `?` y Guardar a 500 Hz.
La captura posterior está activa en DeX con límite solicitado/aplicado de 500 Hz,
sin descartes, muestras pendientes ni liberaciones sin verificar. El único cambio
de perfil es la frecuencia guardada de 0 a 500; se conservan selección y demás
perfiles. En Entrenamiento, el usuario aprobó la estabilidad algo mayor al disparar
M1 con movimientos pequeños y la conservación de los giros rápidos. Esta prueba
corresponde al G502 y teclado USB usados en DeX y no certifica cada modelo. Al
terminar, el usuario dejó el editor abierto, sin sesión activa, contactos,
captura o errores; el perfil conserva 500 Hz y precisión habilitada.
No mide polling USB ni latencia hasta imagen.

La corrección posterior de estabilidad de cámara suma 19 regresiones y aprobó
**590 pruebas JVM**; el guard JSON revisó **114 clases**. En cámara continua,
`CameraIdlePolicy` mide 80 ms de quietud desde recepción local y último ACK.
El host requiere generación/contexto vigentes, colas y pacer vacíos, puente
nativo sin callbacks/muestras pendientes y ningún botón de mouse mantenido.
Sólo retira el ID 9 si salió del display o acumuló recorrido L1 de dos veces la
dimensión mayor; tras el ACK se restablece el ancla y el siguiente movimiento
abre un nuevo contacto. Se conservan los otros dedos, su `downTime`, captura y
modo; no se emite un MOVE al ancla. Una cola de callbacks vacía no constituye
una barrera atómica con el kernel.

En cámara por región se publica la primera muestra después del recentrado
antes de agrupar las siguientes. El modelo conserva desplazamiento y bordes,
con una entrega adicional por reinicio y la ventana UP/DOWN todavía presente.
El solapamiento no se habilita por defecto. La nueva APK está instalada y
conserva el perfil actual del usuario a 100 Hz y sus posiciones. En una prueba
física de giros, pausas, WASD y M1, el usuario confirmó cámara continua estable y
fluida; se observaron 32 retiros con el mismo ID de captura, sin errores. Después
indicó que renovar sólo al quedarse quieto no cubre su movimiento casi constante.
La cámara por región mejoró, pero mantiene tirones según su prueba física: esa
corrección sigue parcial. La validación anterior de 571 pruebas y
su prueba física a 500 Hz conserva su alcance histórico.
Investigación, modelo, artefacto y alcance (informe local no distribuido).

La comparación posterior por solapamiento tampoco eliminó los tirones. La
siguiente versión conserva el reinicio secuencial y añade `injectCameraReset`
como método Binder 26, sin modificar el prefijo anterior de 25 métodos.
`CameraResetSequence` admite UP/DOWN/primer MOVE de cámara y, en el ensayo
intercalado, DOWN nuevo/UP antiguo/primer MOVE. Ambos mantienen
los IDs y coordenadas de los demás owners. Se usa una llamada Binder y tres
envíos al worker con journal y ACK individuales. Cada etapa vuelve a comprobar
propiedad/contexto; la consulta de foco puede solaparse con el ACK anterior,
con frescura acotada. No es una transacción atómica del dispatcher o del juego.

`CameraResetClient` crea un pipe por operación. El guardian publica un registro
atómico de 12 bytes tras preparar cada intento y antes de emitirlo. La app
conserva el pipe, cierra su escritor local y lee EOF; `CameraResetProgress`
valida hasta tres registros y el retorno Binder. Si se pierde la respuesta,
mantiene el último intento posible y sólo da por confirmados los anteriores.
Progreso incoherente bloquea el candidato local y delega el cierre al journal,
sin CANCEL inventado ni replay. `abortUnsent` sólo retira un intento preparado
cuando la escritura falló antes de entrar al worker.

El ensayo continuo del APK `773E0159…` renovaba el ID 9 cada 4096 unidades L1
durante movimiento. El usuario observó cortes y cambios de velocidad y no lo
aceptó. El prototipo se retiró del código de producción. La operación compacta
se conserva para cámara por región; su prueba física todavía muestra una pausa
al recentrar. Los
runners mantienen la cámara al final del arreglo de punteros; InputLab conserva
su ruta sintética sin esta operación que requiere captura propia. Un backend
sin la capacidad nueva utiliza la ruta anterior.

La etapa compacta aprobó **620 pruebas JVM** y revisó **117 clases** de JSON. Pasaron
seis casos Android de Binder/PFD: muerte de un proceso shell fixture tras los
prefijos 0–3, retorno completo y registro truncado. El cliente real conservó los
intentos y rechazó el truncado. Es una prueba de transporte sin inyección ni
cambio del backend real; sus ACK son simulados. Ese éxito de transporte no
contradice el resultado físico negativo de su cámara continua. El APK `33F00F…`
corresponde a la etapa previa de pausas de 80 ms y conserva sus resultados parciales.

El APK de pausas breves `54597D…` vuelve a la entrega continua anterior y renueva sólo
durante quietud observada. `CameraIdlePolicy` requiere el máximo entre 20 ms,
tres periodos de movimiento observados y dos periodos del límite de entrega.
Mantiene el mínimo de dos bloques de 16 intervalos con coste constante, ignora
tiempos regresivos/duplicados y gaps superiores a 100 ms. El plazo sigue usando
recepción local y último ACK, junto con las comprobaciones de contexto, colas,
botones y geometría existentes. Un único Runnable de sesión se reutiliza para
las comprobaciones. No mide polling del hardware ni garantiza un umbral universal.

`suspendMouseButton` permite asignar M1–M5 como alternativa tipada a `suspendKey`.
Vale cero en perfiles anteriores; no se permite combinar ambas asignaciones ni
conflictos con otras acciones. La liberación física precede a los gates de
cursor/transición para no mantener una suspensión obsoleta. El usuario validó
M4/M5 y mantener/soltar en el APK `4A22D8…`; el ajuste M5 explícito se conserva
en el APK final. Los hashes de perfiles coinciden antes/después de cada instalación.

La etapa final aprobó **639 pruebas JVM**, **62 pruebas Flutter**, análisis
Flutter y **117 clases** de JSON. Con el APK final instalado, el usuario confirmó
cámara continua fluida y estable durante aproximadamente un minuto de juego
normal en DeX. El snapshot registra cinco retiros de quietud, umbral 20 ms, cero
reinicios forzados y cero operaciones compactas, sin errores o liberación incierta.
El perfil conserva 100 Hz, M5 y sus coordenadas modificadas. La cámara por región
con transporte compacto sigue mostrando una pausa al recentrar según la prueba
física; ninguna de estas observaciones promete ausencia absoluta de cortes.

El ensayo intercalado es una opción RAM con valor secuencial por
defecto. Añade el dedo nuevo antes de retirar el antiguo, comparte `eventTime`
de esos dos bordes y conserva ACK individual, pipe, destino y demás contactos.
La presión del dedo retirado es cero. La ordenación de IDs es opt-in para ese
ensayo y evita el fallback por reuso de un ID ordinario menor; falta de espacio,
otro ID de cámara ocupado y muestras que no caben desde el ancla conservan el
fallback secuencial. El foco mantiene su vigencia de 8 ms desde el inicio de la
consulta y se comprueba por etapa. La integración aprobó **664 pruebas JVM** y
revisó **121 clases** de JSON. El usuario rechazó el APK de ensayo `BA5B5B…` por
el tirón del borde y el arrastre de cámara con M1 después de cruzarlo. La investigación de
QtScrcpy, XtMapper, KeySync y OpenMapper usa fuentes y licencias fijadas, sin
copiar su código ni asumir que todos hayan resuelto el recentrado.
Referencias y alcance de la comparación (informe local no distribuido).

El ensayo RAM `deferred` del APK `20166F…` sí recibió aceptación física en
Entrenamiento sobre DeX para giros largos sin y con M1, WASD, pausas y sensibilidad:
«Va bien, me gusta». Usa el contacto continuo ID 9 durante movimiento y reserva
el umbral del 70 % de la región para permitir un retiro en quietud; M1 mantenido
impide ese retiro. No fuerza UP por cruzar la región mientras se mueve. Conserva
los límites finitos de coordenadas y las comprobaciones de destino y recuperación.

La integración persistente anterior ofrecía los valores `continuous`, `smooth` y `bounded`,
presentados como Continua y Región suave. `bounded` se conserva para leer perfiles
antiguos; el editor lo convierte sólo en el borrador a `smooth`. Guardar aplica el
modo elegido y Cancelar conserva el original. El compilador de esa etapa aplicaba
a `smooth` cámara continua y renovación regional sólo en quietud. Se reutilizó
el campo `camera.mode` del schema 9, sin migrar la selección guardada ni cambiar
defaults. Editor y DTO Flutter conservaron identidad y ajustes independientes;
Región suave exponía el tamaño del área. Esta integración histórica aprobó
705 pruebas JVM, 63 Flutter, análisis correcto y revisión de 122 clases de JSON.
El APK `41F2F9…` quedó instalado y activo en DeX, display 2, con captura propia y
política `CONTINUOUS_CAMERA_9`. La instalación conservó los perfiles; después
se cambió únicamente el modo del perfil seleccionado a `smooth`, manteniendo
geometría, sensibilidades, 100 Hz y M5. Esta selección explícita no migra otros
perfiles. La confirmación de activación persistente se distingue de la valoración
física del ensayo RAM anterior.

La correlación temporal usa muestras acotadas bajo carga de movimiento y teclado;
no es una comparación directa con las pruebas aisladas anteriores de accesibilidad,
ni mide tiempo hasta el fotón. Los datos, sus ventanas de retención y límites se
describen en Validación de captura nativa (informe local no distribuido).
En Free Fire en Entrenamiento, con perfil del teléfono, el usuario confirmó WASD,
cámara, M1/M2 y Espacio. También se probaron clic/arrastre de cursor, alternancias
de mochila/mapa, vuelta a cámara y Guardar/Cancelar en el editor. Guardar mantuvo
los ajustes realizados y Cancelar conservó el perfil exactamente igual. El detalle
y el alcance de esa verificación están en Pruebas del juego (informe local no distribuido).
La prueba nativa posterior en DeX confirmó cámara, cursor y ajustes del menú;
su detalle está en Validación de DeX (informe local no distribuido). Otras
configuraciones conservan su necesidad de una prueba propia.

Una prueba de dispositivo combinó un gesto **sintético** de tres contactos con
captura nativa activa y una salida real del foco mediante HOME. InputLab recibió
`CANCEL`, terminó con cero contactos pendientes y cero errores de secuencia; se
comprobó también la liberación de los descriptores evdev. Esta prueba de pérdida
de foco es distinta de la prueba física de teclado y mouse anterior.

El método añadido `IInjector.recoverSession(sessionId)` reintenta el cierre del
journal existente, sin adoptar otro destino ni cambiar su identidad. Solo opera
sobre la misma sesión, paquete, UID y pantalla originales cuando el contexto vuelve
a estar confirmado. La política de recuperación de foco mantiene ese seguimiento
durante la pausa y coordina los intentos con el final de la liberación; no arma
una sesión ni reproduce entradas mantenidas.

`firstBackendTouchFailure` conserva el primer intento fallido y el último toque
confirmado de esa sesión. Distingue el rechazo del framework, la excepción de
inyección, la pérdida de la respuesta del worker y un rechazo del laboratorio.
La consulta de foco utilizada por el diagnóstico y el cálculo de percentiles se
ejecutan fuera del bloqueo del supervisor. Cada MOVE conserva su comprobación
de admisión y respuesta del worker.

El inyector actualiza el estado admitido antes de confirmar el resultado.
El supervisor consume los 37 bytes de la respuesta táctil con `readFully`
en el mismo búfer del comando ya enviado. Verifica cabecera, generación,
sesión y código antes de publicar los tiempos. Una lectura incompleta no
puede reutilizar el resultado anterior. El protocolo de teclado es independiente.
En un éxito ordinario escribe la traza de transición después de enviar la
respuesta. La hora de fin se captura antes del envío. En rechazos, excepciones
y pruebas de fallo escribe el diagnóstico antes de contestar. Se conserva una
respuesta por operación y el supervisor sigue registrándola en el journal.
La validación de coordenadas consulta los contactos previos solo si el punto
sale de pantalla. Para admitirlo exige la cámara 9 en modo continuo, valores
finitos dentro del límite y continuidad del gesto. La excepción para el CANCEL
de recuperación requiere autorización del journal.

`backendDownTiming` y `backendMoveTiming` describen envíos ordinarios aceptados.
Conservan la primera y la peor operación de cada tipo por separado. El primero
incluye los últimos 64 DOWN en `recent` y excluye POINTER_DOWN. El segundo
incluye los últimos 64 MOVE de al menos 12 ms en `recentSlow`.
`focusStartedElapsedNanos` usa el mismo reloj transcurrido que el worker y
las consultas de ventanas. Para relacionar un envío con el receptor se emplean
el orden y los tiempos de evento en milisegundos de actividad del sistema.
No se restan marcas absolutas de relojes distintos.

La prueba de tres contactos en InputLab confirmó el cierre con el mismo guardian y
la misma sesión cuando Android rechazó el CANCEL adicional: `cancelAdmitted=false`
y `reconciledFocusLoss=true`, con cero contactos, sin liberación pendiente y sin
autorresume. Esa reconciliación exige la procedencia del cambio de foco, el rechazo
de una cancelación en un worker de reemplazo y la comprobación independiente de
que el dispatcher está vacío. El parser admite el registro virtual
`deviceId=-1, source=TOUCHSCREEN` únicamente con `Windows: <none>` y una sección
completa; rechaza ventanas presentes, fuentes desconocidas y truncado.

En el juego se verificó también HOME con un contacto activo y el mouse/teclado
quietos: al volver, el mismo guardian y sesión terminaron con cancelación admitida,
cero contactos y estado pausado. El teclado pudo volver a la captura de atajos de
la sesión pausada, sin reanudar el mouse ni generar nuevas teclas durante la
observación posterior. El protocolo de huérfanos se conserva para el caso separado
de perder el guardian completo. Iniciar otro mapeo sigue requiriendo una acción
manual; ninguna de estas recuperaciones certifica por sí sola lo que mostró la GPU.

La compatibilidad de plataforma necesita verificaciones adicionales a las pruebas
JVM. `mapper-core` compila contra `org.json:json:20240303` y lo usa en sus pruebas,
pero Android aporta su propia implementación en ejecución. La sobrecarga
`JSONObject.put(String, float)` de esa biblioteca JVM no existe en Android:
`putValue` fuerza la sobrecarga común de `Object`, sin cambiar el formato de los
perfiles. `tools/check_android_json_abi.py` revisa el bytecode de producción para
rechazar esas referencias incompatibles conocidas. La revisión más reciente comprobó
121 clases sin detectar esas referencias; no es un análisis completo de
compatibilidad de API Android.

Las expresiones regulares del parser WMS deben ser válidas también para ICU en
Android. Los cierres literales de llaves y corchetes se escapan explícitamente y
una prueba comprueba esa regla; el parser se comprobó además con una consulta
de metadatos en el dispositivo. Si una incompatibilidad produce `LinkageError`
durante la inicialización de clases, el proveedor invalida el contexto con
`window_runtime_linkage_error` y detiene nuevas consultas en ese proceso. No
reutiliza una autorización de foco anterior; hace falta corregir y reiniciar el
proceso. Esa consulta confirma lectura de ventanas, no captura física ni mapeo.

Las referencias locales, inventarios, perfiles y registros físicos permanecen en
`evidence/`, excluido del repositorio público. No se incorporó código de un juego.

Se estudió [KeySync](https://github.com/aka-munan/keysync), concretamente
[main `d072b0f`](https://github.com/aka-munan/keysync/tree/d072b0f201310436d0ec3b44a8b6a4b472e03ddd)
y [feature/native `b5646de`](https://github.com/aka-munan/keysync/tree/b5646de04cb6eb8d209b93b67ed9e604a8218a9e),
con [licencia Apache-2.0](https://github.com/aka-munan/keysync/blob/b5646de04cb6eb8d209b93b67ed9e604a8218a9e/LICENSE).
Su rama experimental aporta una referencia conceptual de teclado evdev; el mouse
estudiado aún usa captura de puntero de una View. La implementación de UwU Mouse
es propia y no incorpora esos archivos. Se mantienen los controles de contexto,
destino, reloj, propiedad y recuperación de este proyecto.

## Cursor opaco, teclas compartidas y archivos de perfil

El inicio desde la biblioteca usa el modo cursor. Su visual en juego pertenece
al proceso shell: `TrustedCursorOverlay` crea una ventana pasiva, sin foco ni
entrada, con alpha 1 y `PRIVATE_FLAG_TRUSTED_OVERLAY`. WindowManager exige el
permiso del proceso; no se modifica ninguna política global de Android. Los
tres RPC de presentación se añaden al final de `IInjector`, con autorización
por UID y un token que impide que una instancia antigua oculte al cursor nuevo.
La pérdida de captura retira la ventana. El analizador de contexto excluye sólo
la ventana con UID shell, paquete, título, tipo, flags y ausencia de foco
esperados. Una ventana ordinaria con el mismo título sigue bloqueando entrada.

El editor usa eventos normales de Android, oculta el icono del sistema mediante
`onResolvePointerIcon` y dibuja el mismo cursor opaco sobre sus controles. La
posición inicial y el tamaño se reciben por el puerto de presentación. La
burbuja y los paneles conservan sus zonas de arrastre sin los seis puntos.

El validador admite varias acciones TAP asociadas a una tecla. El motor abre
todos sus contactos en DOWN y los cierra en UP; los DOWN repetidos del teclado
no generan otros contactos. Las direcciones, macros, comandos y botones de
mouse conservan la validación de conflictos.

`ProfileFileActivity` usa Storage Access Framework para crear o abrir JSON, con
lectura acotada, UTF-8 estricto y el importador transaccional existente. Exporta
un único perfil con calibración y selección; importar exige una sesión que
permita cambiar configuración. El explorador concede acceso sólo al URI elegido.

El rechazo explícito de un primer DOWN tiene una recuperación separada: exige
la terminación confirmada de los workers anteriores, rechazo del CANCEL exacto
por una generación nueva y viva, contexto original y una observación global del
dispatcher sin contactos. Un ACK perdido, POINTER_DOWN, otro candidato o un
formato de diagnóstico desconocido no habilitan este cierre. Se registra como
reconciliación, nunca como CANCEL admitido ni entrega verificada al juego, y
no reanuda entradas automáticamente.

La validación de esta etapa aprobó **770 pruebas JVM**, **72 pruebas Flutter**,
análisis Flutter y el guard de compatibilidad JSON sobre **129 clases**. En el
dispositivo se verificaron el inicio en cursor libre, la ventana del cursor
visible con alpha 1, el cursor propio del editor y la exportación real por SAF
a Descargas. Una copia temporal con ID nuevo se importó desde el explorador y
se eliminó después; los perfiles originales y su selección quedaron idénticos.
El APK instalado coincide por SHA-256 con el compilado. La recuperación nueva
de DOWN rechazado tiene regresiones automáticas; el bloqueo observado antes de
instalarla se cerró mediante la ruta existente de recuperación de huérfanos,
con comprobación independiente de ausencia de contactos. Esa recuperación no
se presenta como una cancelación admitida por Android.
