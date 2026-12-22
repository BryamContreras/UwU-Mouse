# Cambios de UwU Mouse

## 0.3.23+75 — 2026-12-22

Cambios desde la versión pública 0.3.8.

- La cámara conserva las fracciones de movimiento durante giros prolongados. Se redujo el trabajo de captura e inyección y se ajustó el procesamiento de entradas mientras Android consulta las ventanas del juego.
- La cámara estándar de Free Fire conserva la compensación horizontal. Se añadieron pruebas de retorno, inversión y sensibilidad, además de mediciones separadas de captura, cola y confirmación de inyección.
- Se mejoró la recuperación al cambiar de ventana o perder el foco. El motor comprueba que los contactos anteriores se hayan liberado antes de reanudar el mapeo.
- Se pueden duplicar perfiles, ajustar valores paso a paso y usar las teclas asignadas con el cursor visible. Se mejoró la posición de la burbuja en DeX.

Para actualizar desde 0.3.4 o posterior con la misma firma, cierra la sesión y el motor, instala el APK de tu arquitectura sobre la aplicación actual y vuelve a activar el motor. Para versiones anteriores, consulta la [guía de migración](docs/MIGRACION_0_3_4.md).

## 0.3.14+53 — en validación

- Se añade «Optimización Mejorada FreeFire» a los ajustes de cámara del perfil, desactivada por defecto. Aplica una compensación horizontal por posición y densidad, con acumulación de fracciones y sin filtros temporales; el modo anterior y Mira precisa conservan su comportamiento.
- Las barras de ajustes del editor y la burbuja incorporan botones −/+ para avanzar un paso, respetando sus límites y la confirmación de cambios.
- Mostrar el cursor ya no activa la escritura con el teclado físico. «Teclado» se activa manualmente desde la burbuja y se desactiva al ocultar el cursor, detener la sesión o cambiar de contexto.
- La elección manual del teclado se conserva al reanudar el mismo cursor desde el menú, incluso durante el reemplazo de su captura. Una pérdida real de captura o una entrada física retenida cancela esa elección.

## 0.3.13+51 — en validación

- Se unifican los nombres del controlador, política, funciones auxiliares y diagnósticos de cámara bajo UwU Mouse, conservando los cálculos, el orden de eventos y el formato de los perfiles guardados.

## 0.3.12+50 — en validación

- Las teclas y botones de juego ordinarios pueden entrar directamente en la cola ordenada del motor cuando conservan la captura, sesión y propietario del puntero. Menú, cursor, modificadores y acciones complejas mantienen sus barreras de interfaz.
- Un MOVE de cámara ya pendiente y el siguiente borde de contacto comparten una llamada Binder acotada. Android sigue recibiendo dos eventos ordenados, cada uno con su confirmación y control de recuperación. Los movimientos del joystick conservan sus límites anteriores.
- La observación positiva de foco se comparte únicamente dentro de esa operación de dos eventos y con vigencia de 8 ms desde el inicio de la consulta. Pausar impide el siguiente envío aún no iniciado sin esperar al monitor de la llamada activa.
- Se sustituye el corte absoluto de 30 minutos por 30 minutos de inactividad desde la última entrada aceptada. Los latidos no renuevan el plazo y una confirmación tardía no revive una sesión cerrada o vencida.
- Se añade una carga aislada de InputLab y se separan las medidas de operaciones compuestas. Sus marcas sintéticas no representan latencia física del mouse.

## 0.3.11+49 — en validación

- Los callbacks nativos que requieren la interfaz comparten un drenaje inmediato y acotado, conservando el orden nativo y las barreras de botones y teclas. Reduce mensajes de Handler sin esperar a completar un lote.
- Mira precisa conserva el tiempo físico reciente entre disparos, limpiando ganancia y dirección en cada pulsación. Los arranques dispersos conservan el intervalo nominal anterior; pausa, discontinuidad y tiempos inválidos limpian el historial.
- Nuevas ventanas de medición física y análisis separado de entrada original, motor y confirmación de inyección. Expone cobertura del buffer, clics realmente observados y contaminación de la carga solicitada.

La ruta de inyección continúa siendo síncrona. Su confirmación no demuestra que el juego haya procesado el evento ni presentado la imagen. Protocolo y límites en [medición de cámara](docs/PVP_LATENCY.md).

## 0.3.8+46 — 2026-11-10

- Se añaden iconos a las opciones de Sistema, apariencia, editor, perfiles y activación; se corrigen iconos de cerrar, actualizar y ajustes que mostraban un mando genérico.
- Se centra el icono junto al texto en los botones del editor y la burbuja.
- Resolución personalizada se configura dentro del panel de Sistema, con un switch y campos de ancho y alto siempre visibles. Encenderlo desbloquea la edición; Aplicar cambios confirma el tamaño.
- Los iconos para aplicar y restablecer comparten la fila de los campos; se simplifica el texto visible del panel.
- En horizontal, Inicio separa en dos tarjetas los accesos a Depuración inalámbrica y Mostrar sobre otras apps.
- Apagar el switch o pulsar Restablecer recupera la configuración anterior. Si aún no se aplicó ningún cambio, el switch solo bloquea la edición sin modificar la pantalla.
- Se elimina la Activity de resolución. El menú habilita el foco y libera la captura física mientras se escriben las dimensiones; al terminar de editar recupera su comportamiento habitual.
- El panel conserva su presentación durante el cambio de tamaño y el teclado propio, sin autorizar entradas al juego por esa retención.
- Tras aplicar, la burbuja permite volver a Sistema para restablecer. Mientras la sesión está detenida, no mantiene captura exclusiva de teclado o ratón.

## 0.3.7+45 — 2026-11-10

- Sistema → Resolución personalizada: campos de ancho y alto para adaptar el tamaño lógico de la pantalla del juego, incluida la duplicación HDMI; Aplicar, Restaurar y consulta del tamaño confirmado.
- Conversión de las dimensiones del monitor usando la orientación del juego capturada antes de abrir los ajustes. Se mantiene la resolución física y no se fuerzan densidad ni rotación.
- El cambio detiene el mapeo, invalida preparaciones pendientes y retira la captura de ratón y teclado antes de modificar la pantalla. El perfil guardado no se reescribe; debe revisarse la calibración al volver al juego.
- Motor ADB: operaciones limitadas por pantalla e identidad, verificación del resultado y recuperación de la configuración anterior. Conserva los overrides previos y evita sobrescribir cambios externos posteriores.
- Registro privado para recuperación tras reiniciar el motor y restauración al cerrar el propietario, una vez liberadas las entradas. Sin consultas de resolución por frame ni procesos adicionales.
- Once pruebas de framework: nueva comprobación de cambio y restauración de una pantalla virtual propia sin alterar la principal ni otra pantalla virtual.

El ajuste afecta al tamaño lógico de la pantalla donde se ejecuta el juego. En duplicación puede cambiar también la imagen del teléfono; su efecto está sujeto a las capacidades del dispositivo y del adaptador de vídeo.

## 0.3.6+44 — 2026-11-10

- Cámara Free Fire: integración reversible de la curva de compensación. Las entradas opuestas equivalentes vuelven al mismo punto táctil y dividir un movimiento en muestras no altera su resultado.
- Free Fire consume la primera muestra tras confirmar el contacto, también al volver de Suspender; evita perder el inicio de un giro.
- Renovación del contacto de cámara al agotar el recorrido finito, conservando los demás dedos y la liberación verificada.
- Las muestras aisladas de ratón usan la misma admisión directa que los lotes, sin esperar al hilo de interfaz ni crear arrays por muestra.
- Agrupación acotada de lotes consecutivos bajo carga, conservando cada muestra, su tiempo y las barreras de teclas, botones y cambios de modo.
- Presupuesto de antigüedad de 100 ms para la cámara física: descarta movimiento obsoleto, conserva muestras recientes y expone métricas del recorrido desde el reloj nativo hasta el motor.
- Diagnóstico sintético en InputLab para inversiones, lotes, muestras antiguas y renovación con joystick, disponible en teléfono y pantalla externa sin modificar perfiles guardados.

Los giros grandes pueden sentirse distintos: se conserva la curva local de compensación, pero se elimina la aproximación anterior que dependía del tamaño de cada muestra. La igualdad táctil no garantiza por sí sola igualdad de orientación en cada juego.

## 0.3.5+43 — 2026-11-10

- Corrige el cierre de sesión en Samsung DeX cuando Android conserva únicamente un cursor de ratón con fuente combinada `TOUCHSCREEN | MOUSE`. Se exige que no haya contactos pulsados ni punteros interceptados y que la captura y todos los inyectores estén detenidos, igual que en el teléfono.
- El cierre automático puede usar una consulta válida de tareas aunque el escritorio no tenga una aplicación enfocada. Minimizar, cambiar de foco o mover el juego a otra pantalla conserva la pausa y no se interpreta como salir del juego.
- La geometría se consulta con un contexto de ventana de la pantalla solicitada. Evita heredar el tamaño de DeX al preparar el perfil del teléfono; conserva un único contexto reutilizable y lo descarta al desconectar su pantalla.
- Los diagnósticos conservan el resultado de tareas junto con la instantánea de ventanas para distinguir ausencia, inventario desconocido y pérdida de foco.
- Amplía las regresiones de pantalla principal y externa, y la suite de framework a diez comprobaciones, con cierre de overlays propios y desconexión de una pantalla virtual en Android API 34–37.
- Mantiene el identificador `dev.uwumouse.app` y el formato de perfiles de 0.3.4.

## 0.3.4+42 — 2026-11-09

Actualización de desarrollo con mejoras de rendimiento, cierre de sesiones, ajustes y repetición. Cambia el identificador Android a **`dev.uwumouse.app`**. Android la instala como una aplicación nueva: **exporta los perfiles desde la instalación anterior antes de cambiar, impórtalos en la nueva y vuelve a conceder los permisos**. El certificado compartido no migra datos entre identificadores. [Guía de migración](docs/MIGRACION_0_3_4.md).

### Repetición en bucle

- **Mantener en bucle** inicia Repetir con una pulsación y lo detiene con otra, sin mantener la tecla o botón pulsado.
- El **Temporizador (segundos)** aparece al habilitar el bucle. Admite enteros de **0 a 86400**; `0` deja el bucle sin límite. Cada nueva activación empieza el plazo de nuevo.
- Se conserva el intervalo de **30–5000 ms** y el modo anterior de mantener pulsado por defecto.
- Pausar, cerrar, cambiar de perfil o entrar al cursor cancela las tareas y libera los contactos. El temporizador usa la programación de los pulsos, sin añadir hilos ni ráfagas para recuperar intervalos perdidos.
- Los perfiles anteriores mantienen sus asignaciones y usan los valores predeterminados de los campos nuevos.

### Cierre de sesiones

- **Cerrar sesión** se encuentra en la tarjeta de sesión de Inicio y aparece únicamente mientras existe una sesión, incluido un cierre pendiente o una sesión bloqueada. La barra inferior conserva Inicio y Ajustes.
- El cierre puede solicitarse aunque haya una lectura de estado o un inicio pendiente; las respuestas anteriores no reactivan el mapeo.
- Se refuerza la reconciliación cuando un toque físico sustituye la secuencia inyectada. El cierre sigue pendiente hasta confirmar que Android no conserva contactos.
- La desaparición confirmada de la tarea y ventana del juego cierra la sesión automáticamente. Perder foco o minimizar conserva la pausa; si no puede comprobarse la salida, queda disponible el cierre manual.

### Interfaz y personalización

- Inicio muestra filas compactas de **Depuración inalámbrica** y **Mostrar sobre otras apps**, con check verde, X roja o estado neutral mientras se consulta Android.
- **Ajustes → Conexión** incluye el acceso a Android para encender o apagar la depuración inalámbrica. La activación del motor solo se ofrece cuando hace falta; se retiran los indicadores técnicos redundantes de captura y motor.
- La pestaña Ajustes permite elegir los estilos de cursor **Clásico, Oscuro, Cian y Rosa**.
- La burbuja ofrece **No molestar**, con acceso al permiso de Android y consulta de su estado.
- Se mejoran dibujo, posición y opacidad de controles, burbuja y monitor opcional de FPS y batería, manteniendo los límites de opacidad para que los toques lleguen al juego.

### Rendimiento y tareas de fondo

- Captura y watchdog esperan hasta un vencimiento o una señal, reduciendo despertares periódicos sin entrada.
- El cursor agrupa posiciones con un buzón y conserva una única entrega visual pendiente por frame.
- Se omiten relayouts, invalidaciones y movimientos táctiles redundantes, y se reutiliza geometría del editor.
- La cámara deja de programar comprobaciones de inactividad cuando no conserva contacto ni reinicio pendiente.
- El monitor limita su muestreo a una consulta en vuelo y cancela trabajo futuro al ocultarse; los timers de activación se detienen en segundo plano.
- Los buffers de latencia mantienen índices y tamaños acotados durante usos prolongados.

Estos cambios eliminan trabajo identificado en el código; no se publica una mejora medida de latencia hasta la imagen, temperatura o consumo. La estabilidad durante partidas de varias horas sigue requiriendo validación física. [Revisión de rendimiento](PERFORMANCE_REVIEW.md).

### Verificación

La validación local del identificador nuevo aprobó **103 pruebas Flutter**, **901 pruebas JVM**, análisis Flutter, lint Android y construcción release. Las **16 pruebas C++ de captura** pasaron con g++ en Linux. También pasaron los guards de arquitectura, ABI JSON y alineación nativa; sus alcances se describen en la documentación de CI.

En el teléfono se comprobó el bucle con un receptor InputLab independiente: continuación después de soltar, temporizador de un segundo, segunda pulsación y pausa; recibió **47 eventos táctiles**, con **cero errores de secuencia y cero contactos pendientes**. Es una prueba de entrada sintética sobre el recorrido real de inyección; no sustituye una prueba de teclado/ratón físico en todos los juegos. Los perfiles originales se conservaron.

La prueba se repitió desde un arranque en frío con el identificador nuevo: **42 eventos válidos**, cero errores y cero contactos o repeticiones pendientes. El diagnóstico espera a que termine de prepararse la captura antes de enviar sus entradas sintéticas. La migración mantuvo exactamente los perfiles y el perfil seleccionado.

GitHub Actions verifica los tres APK de desarrollo y la compatibilidad de framework en Android API 34, 35, 36 y 37. El release utiliza los APK y sus sumas SHA-256 de la ejecución del commit publicado; además de firma y arquitectura, se comprueban su identificador Android y versión.
