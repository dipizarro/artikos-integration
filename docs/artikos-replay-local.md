# Artikos captured XML local replay

## Objetivo

Definir el procedimiento para ejecutar localmente una o varias nóminas
CMP y HNR de Artikos extraídas manualmente desde SoapUI, antes de una
prueba de integración remota autorizada.

Este replay no agrega endpoints, no consulta `NOMFACTERP`, no confirma `NOMFACTCONFIR` real y no envia `NOMFACTRES` real a Artikos. Usa el soporte existente `artikos.source.mode=local-xml`.

## Cuándo usarlo

Usar este procedimiento cuando:

- Artikos disponibiliza una nomina real en QA.
- El XML fue extraido manualmente desde SoapUI.
- Se quiere validar parser, lookup ASI, mapper Procurement, POST Procurement, `NOMFACTRES` local y `CONTROL_NOMINA` antes de correr remoto.

## Paso 1: ubicar el XML capturado

Ruta esperada para este sprint:

```properties
classpath:samples/ZSVIDA_Nom15965_v2.xml
```

Si el XML contiene datos reales sensibles y no debe versionarse, usar una ruta externa local:

```properties
file:C:/secure-local/artikos/ZSVIDA_Nom15965_v2.xml
```

La carpeta `src/test/resources/samples/artikos/captured/` queda disponible para XML capturados sanitizados o autorizados.

Para HNR, seleccionar una nómina QA autorizada con documentos 885 o 886,
una distribución contable por documento y cuentas homologadas en ASI QA.
El [fixture sintético HNR](../src/test/resources/samples/hnr-synthetic-v2.xml)
sirve para las pruebas automatizadas. Sus datos pueden no existir en los
maestros QA.

## Paso 2: configurar modo local XML

Configurar o revisar `src/main/resources/application-local.properties`. El
mismo archivo y las mismas conexiones se usan para CMP y HNR:
`app.datasource.*` para Oracle de aplicación y lookup ASI,
`batch.datasource.*` para metadatos batch y `procurement.client.*` para
Procurement. Seleccionar un XML con `artikos.source.local-xml-path` o un
directorio de XML con `artikos.source.local-xml-directory`.

```properties
artikos.source.mode=local-xml
artikos.source.local-xml-path=classpath:samples/ZSVIDA_Nom15965_v2.xml
artikos.source.local-xml-directory=
artikos.confirm.enabled=false
artikos.result.enabled=false

procurement.integration.enabled=true
procurement.client.enabled=true
```

La familia se determina automáticamente desde `Tipo_Documento` en el XML.
`procurement.integration.enabled` selecciona el procesamiento real o simulado
del batch para ambas familias. `procurement.client.enabled` controla el cliente
HTTP en el batch y en el envío individual.

### Replay de directorio CMP/HNR

Para una carpeta de nóminas del mismo perfil, usar:

```properties
artikos.source.mode=local-xml
artikos.source.local-xml-path=
artikos.source.local-xml-directory=file:./src/main/resources/samples
artikos.source.local-xml-pattern=*.xml
```

Se debe informar exactamente una ruta de archivo o directorio. El patrón
es un glob de nombres de archivo, `*.xml` por defecto, y la búsqueda se
limita a los archivos regulares del primer nivel. La fuente ordena los
archivos por nombre (orden lexicográfico) y valida todos los seleccionados
antes de entregar la primera nómina. Un XML inválido, un `Numero_Nomina`
ausente, no positivo o repetido, o un destinatario incompatible con el
perfil del job producen un error de lectura y el job queda `FAILED` antes
de crear controles o hacer POST. Un directorio sin coincidencias termina
`COMPLETED` con cero nóminas.

Cada archivo se parsea individualmente. El job conserva un único perfil:
VIDA acepta `001`, `ZSVIDA`, `ZSGVIDA`; GENERALES acepta `002`,
`ZSGRALES`. Las familias CMP y HNR pueden convivir en la misma ejecución
cuando pertenecen al mismo perfil. Si la carpeta de origen mezcla ambos
destinatarios, seleccionar por perfil mediante el patrón o preparar una
carpeta de entrada autorizada con copias de los XML correspondientes.

Ejemplo PowerShell desde la raíz del repositorio para seleccionar los XML
VIDA de una carpeta mixta. Las copias se guardan en una ruta ignorada por
Git y los originales se conservan.

```powershell
$perfil = 'VIDA'
$destinatarios = if ($perfil -eq 'VIDA') { @('001', 'ZSVIDA', 'ZSGVIDA') } else { @('002', 'ZSGRALES') }
$seleccion = @(Get-ChildItem -LiteralPath './src/main/resources/samples' -File -Filter '*.xml' |
  Where-Object {
    $nodos = @(Select-Xml -LiteralPath $_.FullName -XPath "//*[local-name()='Cabecera']/*[local-name()='Msg_To']" -ErrorAction Stop)
    if ($nodos.Count -ne 1) { throw "Msg_To ausente o ambiguo en $($_.Name)" }
    $destinatarios -contains $nodos[0].Node.InnerText.Trim()
  })
$replay = Join-Path (Get-Location) ('diagnostics/replay-input-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $replay -Force | Out-Null
$seleccion | ForEach-Object { Copy-Item -LiteralPath $_.FullName -Destination $replay }
$rutaReplay = 'file:' + ($replay -replace '\\', '/')
$cantidad = $seleccion.Count
$rutaReplay
$cantidad
```

Usar el valor de `$rutaReplay` en `artikos.source.local-xml-directory`,
dejar `local-xml-path` vacío y mantener los flags de confirmación y
resultado deshabilitados. Eliminar las copias conforme a la política de
retención de evidencia local. Para GENERALES, repetir la preparación con
ese perfil y ejecutar un job independiente.

### Restricciones temporales para HNR

Para HNR, el guard exige que los perfiles Spring activos sean exclusivamente `local` o
`qa`, que el origen sea `local-xml` y que `artikos.confirm.enabled` y
`artikos.result.enabled` estén en `false`. Los perfiles productivos quedan
bloqueados.

Antes de probar con servicios reales, incluido el lookup del preview, confirmar
con el responsable del entorno que las tres conexiones efectivas del archivo
local apuntan a QA. Esta comprobación es requisito antes de cualquier POST real,
individual o desde el batch. Confirmar también el destino detrás de cualquier
alias o proxy. Esta verificación es operacional. El perfil Spring y el guard
no identifican el entorno de las conexiones. Si algún destino no está
confirmado, posponer la prueba real.

Antes del replay HNR, comprobar mediante las
[consultas de solo lectura](sql-queries.md#tasa-institucional-y-homologaciones-hnr-en-asi-qa)
que las cuentas de cada distribución tienen la homologación RET o EXE que
corresponde al `Monto_IVA` de su documento. Para RET, comprobar también
el permiso APP y la tasa vigente. Retirar de la configuración local las
claves antiguas de porcentaje temporal e impuesto fijo HNR. Para
evidencia JSON, activar la captura opcional del paso siguiente.

No versionar rutas locales privadas ni payloads con datos reales si no estan sanitizados.

## Paso 3: levantar la aplicacion local

Comando de arranque con perfil local y archivo de configuracion local:

```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=local" "-Dspring-boot.run.arguments=--spring.config.additional-location=file:./src/main/resources/application-local.properties"
```

Para conservar evidencia CMP o HNR de esta sesión, agregar
`procurement.diagnostics.capture-enabled=true` al mismo archivo local antes
de arrancar (directorio `procurement.diagnostics.capture-directory=./diagnostics/procurement`).
Al iniciar desde la raíz, las capturas aparecen en
`diagnostics/procurement/<fecha>/nomina-<numero>/`. Correlacionar el request,
la respuesta y la metadata por el UUID del nombre del archivo. La metadata
de batch incluye `jobExecutionId`, `numeroNomina` e `idDocumento`. El preview
produce su propio JSON con sufijo `-preview.json`. Limitar el acceso a los
archivos, eliminarlos periódicamente y desactivar la captura después de la
prueba. Ver [formato y estados de captura](procurement-integration.md#captura-local-de-payloads-cmp-y-hnr).

### Preview opcional o envío individual

El batch del paso 4 puede ejecutarse directamente. Para usar el diagnóstico,
configurar `app.diagnostics.enabled=true` y `server.address=127.0.0.1` en el
mismo archivo local antes de arrancar. Preview hace el lookup ASI de lectura
y devuelve el JSON sin llamar a Procurement. Para una sesión dedicada a
preview se pueden dejar `procurement.client.enabled` y
`procurement.integration.enabled` en `false`. Aplican los mismos controles
HNR. El diagnóstico usa `rawXml` o el fixture de `atk.batch.sample-file`.
Enviar `rawXml` para inspeccionar el mismo XML que se seleccionó para el batch.

```powershell
$perfil = 'VIDA'  # Usar GENERALES si corresponde al XML.
$xml = Read-Host 'Ruta del XML autorizado'
$indice = [int](Read-Host 'Índice base cero del documento')
$diagnostico = 'http://127.0.0.1:8080/api/v1/dev/procurement/documents'
$payload = @{profile=$perfil; documentIndex=$indice; rawXml=(Get-Content -LiteralPath $xml -Raw)} | ConvertTo-Json -Compress
Invoke-RestMethod -Method Post -Uri "$diagnostico/preview" -ContentType 'application/json; charset=utf-8' -Body $payload | ConvertTo-Json -Depth 20
```

Para enviar ese documento individualmente a Procurement QA, habilitar
`procurement.client.enabled=true` en el mismo archivo y arrancar con el mismo
comando si se cambió la configuración. El envío individual es independiente de
`procurement.integration.enabled`, que selecciona el procesamiento del batch.

```powershell
Invoke-RestMethod -Method Post -Uri "$diagnostico/test" -ContentType 'application/json; charset=utf-8' -Body $payload
```

### Captura local de operaciones SOAP Artikos

Para guardar evidencia de NOMFACTERP, NOMFACTCONFIR y NOMFACTRES, agregar
al archivo local antes del arranque:

```properties
artikos.diagnostics.capture-enabled=true
artikos.diagnostics.capture-directory=./diagnostics/artikos
```

La captura está desactivada por defecto y solo escribe cuando todos los
perfiles Spring activos son `local` o `qa`. En replay, mantener
`artikos.source.mode=local-xml` y `artikos.result.enabled=false`.
En replay, el batch guarda en UTF-8 únicamente el XML consolidado y su
metadata (`LOCAL_ONLY` o `DRY_RUN`). Fuera del replay, una llamada SOAP
efectiva tiene un request preparado y un archivo de respuesta por intento
con contenido recibido. Todos los archivos del intercambio comparten el
prefijo `job-<jobExecutionId>-<OPERACIÓN>-<uuid>`.

```text
diagnostics/artikos/<AAAA-MM-DD>/general/
  job-<id>-NOMFACTERP-<uuid>-soap-request.xml
  job-<id>-NOMFACTERP-<uuid>-soap-response-1.xml
  job-<id>-NOMFACTERP-<uuid>-metadata.json
diagnostics/artikos/<AAAA-MM-DD>/nomina-<numero>/
  job-<id>-NOMFACTCONFIR-<uuid>-soap-request.xml
  job-<id>-NOMFACTRES-<uuid>-nomfactres.xml
```

Si falta el ID de job, el prefijo usa `job-desconocido`. NOMFACTERP
conserva `numeroNomina: null` y queda en `general/`. El transporte aún
desconoce la nómina y la fuente remota conserva su parseo existente.
NOMFACTCONFIR y NOMFACTRES usan el número disponible. Solo la metadata de
NOMFACTRES lleva estado y conteos de documentos.

La metadata registra `PREPARED` antes de un POST. En la lista
`attemptHistory`, cada intento registra su propio estado y código HTTP
cuando existe. `HTTP_RESPONSE` indica que se leyó una respuesta HTTP sin
error HTTP. El resultado funcional se consulta en el cuerpo SOAP.
`HTTP_ERROR` identifica un HTTP de error, `RESPONSE_READ_ERROR` un fallo
al leer el cuerpo y `NO_HTTP_RESPONSE` un fallo sin código HTTP. Si hay un
500 seguido de timeout, queda el cuerpo del primer intento y el estado
final refleja el timeout. Los fallos de escritura emiten un aviso
sanitizado y el procesamiento mantiene su resultado.

La ruta relativa parte del directorio de ejecución y `/diagnostics/`
está excluido de Git. Las copias SOAP ocultan tokens, credenciales
reconocidas, campos `URL_Documento` y URLs con parámetros, fragmentos o
credenciales. Los cuerpos utilizados por la integración conservan su
contenido. Como las capturas todavía pueden incluir datos personales y
contables, restringir el acceso, eliminarlas periódicamente y desactivar
la captura al terminar. Compartir solo ejemplos sanitizados. Ver
[validación de NOMFACTRES HNR](evidence/procurement-hnr-local-e2e.md#validación-de-nomfactres-hnr).

## Paso 4: ejecutar el batch

Endpoint:

```http
POST /api/v1/nominas/batch/start
```

Body:

```json
{
  "profile": "VIDA",
  "dryRun": false
}
```

Ejemplo PowerShell:

```powershell
$body = @{
  profile = "VIDA"
  maxNominas = 1
  dryRun = $false
} | ConvertTo-Json

Invoke-RestMethod `
  -Method Post `
  -Uri "http://localhost:8080/api/v1/nominas/batch/start" `
  -ContentType "application/json" `
  -Body $body
```

Para el batch con Procurement, iniciar con ambos flags
`procurement.client.enabled=true` y `procurement.integration.enabled=true`
en el mismo archivo. En replay masivo, ajustar `maxNominas` según la
selección, sin superar `atk.batch.max-nominas-per-run` (50 por defecto).
Por ejemplo, después de confirmar que los destinos son QA:

```powershell
$body = @{ profile = $perfil; maxNominas = $cantidad; dryRun = $false } | ConvertTo-Json
$job = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/api/v1/nominas/batch/start' -ContentType 'application/json' -Body $body
$job
```

El reader entrega una nómina por vez hasta agotar la selección o alcanzar
el límite. Mantener `atk.batch.real.chunk-size=1` para el replay. Una
ejecución nueva vuelve a recorrer los archivos desde el inicio. La política
de reproceso conserva el historial de `CONTROL_NOMINA`: una nómina cuyo
último estado sea OK omite Procurement y genera un nuevo resultado local.
Se contabiliza en `maxNominas` igualmente. Las nóminas previamente NOK o
ERROR siguen la política de reproceso existente. Para probar POST y su
evidencia usar números QA pendientes de procesamiento. En dry-run se
genera el resultado simulado sin POST ni registro de control.

## Paso 5: validar resultado

Validar que:

- el parser leyo `numeroNomina`;
- lookup ASI resolvio items;
- JSON Procurement fue generado;
- `POST /api/v1/document` respondio `0`, `-20` o NOK funcional;
- `CONTROL_NOMINA` fue actualizado;
- `NOMFACTRES` fue generado localmente;
- no se llamo `NOMFACTCONFIR` real;
- no se envio `NOMFACTRES` real a Artikos.

Logs esperados:

```text
sourceMode=local-xml
Skipping Artikos NOMFACTCONFIR
operation=PROCUREMENT_POST_DOCUMENT
Skipping Artikos NOMFACTRES send
```

Consulta sugerida:

```sql
SELECT JOB_EXECUTION_ID,
       NUMERO_NOMINA,
       TOTAL_DOCUMENTS,
       TOTAL_OK,
       TOTAL_NOK,
       STATUS,
       ERROR_MESSAGE,
       CREATED_AT,
       UPDATED_AT
FROM CONTROL_NOMINA
ORDER BY CREATED_AT DESC;
```

Con `app.endpoints.operations.enabled=true`, consultar el estado del job y
recuperar el NOMFACTRES generado localmente:

```powershell
$jobId = [long](Read-Host 'jobExecutionId devuelto por start')
$nomina = [long](Read-Host 'Numero_Nomina del XML ejecutado')
$batch = 'http://localhost:8080/api/v1/nominas/batch'
Invoke-RestMethod -Uri "$batch/$jobId"
# Consultar resultados después de que termine el job.
$resultado = Invoke-RestMethod -Uri "$batch/$jobId/results/$nomina"
$resultado.nomfactresXml
```

Para HNR, usar los [escenarios de evidencia](evidence/procurement-hnr-local-e2e.md)
para contrastar payload, persistencia y evidencia de rechazos o duplicados.

Para verificar persistencia, seguir las [consultas de solo lectura ASI QA](sql-queries.md#persistencia-hnr-en-asi-qa).
Correlacionar por `jobExecutionId`, nómina y documento la captura Procurement
con el control y la captura NOMFACTRES. En una ejecución masiva, comprobar
una fila de control y un NOMFACTRES por nómina y los pares request/response
cuando hubo POST efectivos. La
consulta distingue `NUM_DOCHON` del folio interno asignado por Procurement.

## Checklist antes de ejecutar

- [ ] XML capturado guardado.
- [ ] XML sanitizado o autorizado si se va a versionar.
- [ ] `artikos.source.mode=local-xml`.
- [ ] `artikos.confirm.enabled=false`.
- [ ] `artikos.result.enabled=false`.
- [ ] `procurement.integration.enabled=true`.
- [ ] `procurement.client.enabled=true`.
- [ ] Conexion Oracle disponible.
- [ ] Periodo/configuracion ASI correcta.
- [ ] Para HNR, verificar operacionalmente los destinos QA compartidos antes de usar servicios reales.
- [ ] Logs en nivel adecuado.
- [ ] Debug request/response activado si se quiere revisar JSON.

## Checklist despues de ejecutar

- [ ] `CONTROL_NOMINA` con status `OK`, `NOK` o `ERROR`.
- [ ] `totalDocuments` correcto.
- [ ] `totalOk` y `totalNok` correctos.
- [ ] Request Procurement guardado si debug esta activo.
- [ ] Response Procurement guardado si debug esta activo.
- [ ] `NOMFACTRES` generado.
- [ ] `statusCode=-20` interpretado como OK idempotente si aplica.
- [ ] Errores funcionales distintos a duplicado interpretados como NOK.
- [ ] No hubo llamada real a `NOMFACTCONFIR`.
- [ ] No hubo envio real de `NOMFACTRES`.

## Criterios para pasar a prueba remota real

Los criterios de esta sección describen el paso posterior del flujo CMP.
HNR permanece limitado a pruebas locales o QA. Su activación requiere validar
el contrato y obtener aprobación por separado.

Solo pasar a integracion real remota si:

- el XML real capturado se procesa localmente sin error tecnico;
- Procurement responde OK o `-20` idempotente para los documentos esperados;
- no hay `ProcurementMappingException`;
- no hay lookup ASI faltante;
- `NOMFACTRES` generado tiene `CantidadInformados`, `CantidadOK` y `CantidadNOK` correctos;
- `CONTROL_NOMINA` queda `OK` o `NOK` funcional esperado, no `ERROR` tecnico;
- se valido que el XML corresponde a la misma nomina que se va a procesar remotamente;
- el equipo confirma que la nomina sigue disponible en Artikos para confirmacion/procesamiento real.

## Diferencia con local E2E

- `docs/local-e2e-testing.md`: pruebas locales con XML de ejemplo o fixture de desarrollo.
- `docs/artikos-replay-local.md`: replay local con XML real capturado desde SoapUI antes de una prueba remota real.

## Paso siguiente

Para CMP, si el replay local funciona sin error tecnico y el equipo confirma que la nomina sigue disponible en Artikos, el siguiente paso es ejecutar la prueba remota real:

```text
docs/artikos-remote-e2e.md
```

## Seguridad de datos

- No subir tokens, passwords, URLs privadas ni XML con datos sensibles no autorizados.
- Mantener `src/main/resources/application-local.properties` fuera de Git.
- Si se requiere guardar evidencia, usar ejemplos sanitizados.
- Para XML reales no versionables, usar `file:` con una ruta local segura.
