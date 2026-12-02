# Artikos captured XML local replay

## Objetivo

Definir el procedimiento para ejecutar localmente una nómina CMP o HNR de Artikos extraída manualmente desde SoapUI, antes de una prueba de integración remota autorizada.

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

Para HNR, seleccionar una nómina QA autorizada con documentos 885 o 886 y
cuentas homologadas en ASI QA. El [fixture sintético HNR](../src/test/resources/samples/hnr-synthetic-v2.xml)
sirve para las pruebas automatizadas. Sus datos pueden no existir en los
maestros QA.

## Paso 2: configurar modo local XML

Configurar o revisar `src/main/resources/application-local.properties`. El
mismo archivo se usa para CMP y HNR. Conservar allí las conexiones ya
configuradas de Oracle de aplicación, Oracle de metadatos batch y Procurement.
Seleccionar el XML con `artikos.source.local-xml-path`.

```properties
artikos.source.mode=local-xml
artikos.source.local-xml-path=classpath:samples/ZSVIDA_Nom15965_v2.xml
artikos.confirm.enabled=false
artikos.result.enabled=false

procurement.integration.enabled=true
procurement.client.enabled=true
```

### Habilitación adicional para HNR

Para una prueba HNR, verificar por separado que el cliente Procurement y las
dos conexiones Oracle del archivo local apuntan a servicios QA dedicados.
Registrar los destinos aprobados en el mismo archivo, sin credenciales en
las URLs. La [plantilla local](../src/main/resources/application-local.example.properties)
incluye las cuatro propiedades HNR.

```properties
procurement.integration.hnr-enabled=true
procurement.integration.hnr-qa-procurement-base-url=<URL_BASE_PROCUREMENT_QA_APROBADA>
procurement.integration.hnr-qa-app-jdbc-url=<URL_JDBC_ASI_QA_APROBADA>
procurement.integration.hnr-qa-batch-jdbc-url=<URL_JDBC_BATCH_QA_APROBADA>
```

Los valores aprobados son referencias de control. El guard compara la URL de
Procurement con `procurement.client.base-url` y las URLs Oracle con las URLs
JDBC efectivas de Hikari, normalmente configuradas en `app.datasource.url` y
`batch.datasource.url`. Mantener los valores aprobados explícitos e
independientes de las propiedades efectivas. Una referencia automática a la
propia conexión haría coincidir cualquier destino, incluso uno incorrecto.

El guard exige que los perfiles Spring activos sean exclusivamente `local` o
`qa`, que el origen sea `local-xml` y que `artikos.confirm.enabled` y
`artikos.result.enabled` estén en `false`. Si falta alguna aprobación, hay
una diferencia o no se puede verificar el backend de un alias o proxy,
mantener `procurement.integration.hnr-enabled=false`. Para CMP basta la
configuración común. HNR parte apagado y el modo de producción lo bloquea.

Si se quiere revisar payloads de Procurement, habilitar la configuracion de debug que corresponda al entorno local:

```properties
procurement.debug.save-request=true
procurement.debug.save-response=true
procurement.debug.output-path=<LOCAL_DEBUG_PATH>
```

No versionar rutas locales privadas ni payloads con datos reales si no estan sanitizados.

## Paso 3: levantar la aplicacion local

Comando de arranque con perfil local y archivo de configuracion local:

```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=local" "-Dspring-boot.run.arguments=--spring.config.additional-location=file:./src/main/resources/application-local.properties"
```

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
en el mismo archivo. El origen local consume una nómina por instancia.
Reiniciar al cambiar el XML y usar un número de nómina QA aún no procesado
cuando se quiera probar el envío. La política de reproceso puede omitir una
nómina ya registrada como OK.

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

Para HNR, usar los [escenarios y consultas ASI QA](evidence/procurement-hnr-local-e2e.md)
para contrastar payload, persistencia y evidencia de rechazos o duplicados.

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
- [ ] Para HNR, habilitación explícita y tres destinos QA aprobados y coincidentes.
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
