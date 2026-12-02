# Procurement HNR en local y QA (#34)

Las pruebas automatizadas usan XML sintético, ASI simulado y HTTP simulado. La
aceptación del contrato, la escritura de registros en ASI QA y la aceptación de
NOMFACTRES por Artikos quedan pendientes de validación real.

## Configuración de la prueba

El propietario verifica por un canal independiente el destino Procurement QA y
los servicios Oracle QA dedicados a aplicación y metadatos batch. La instancia
de prueba debe usar credenciales QA y acceso de red limitado a esos destinos.
La comparación de configuración comprueba que coincidan las URLs aprobadas con
la URL base del cliente y las URLs JDBC efectivas de Hikari. No identifica por
sí sola a qué backend apunta un alias, proxy o servicio compartido. Si no se
pueden verificar los destinos, dejar `PROCUREMENT_HNR_ENABLED=false`.

Desde la raíz del repositorio, con Java 17 y Maven en el PATH, usar una copia
separada de la plantilla. Introducir destinos aprobados sin credenciales
embebidas en las URLs. Obtener los usuarios y contraseñas del almacén autorizado
e inyectar `APP_DATASOURCE_USERNAME`, `APP_DATASOURCE_PASSWORD`,
`BATCH_DATASOURCE_USERNAME` y `BATCH_DATASOURCE_PASSWORD` en el proceso local.

```powershell
New-Item -ItemType Directory -Force -Path .local-hnr,logs | Out-Null
Copy-Item src/main/resources/application-local.example.properties .local-hnr/application-local.properties

$env:PROCUREMENT_HNR_QA_PROCUREMENT_BASE_URL = Read-Host 'URL base de Procurement QA aprobada'
$env:PROCUREMENT_HNR_QA_APP_JDBC_URL = Read-Host 'JDBC de ASI QA aprobado'
$env:PROCUREMENT_HNR_QA_BATCH_JDBC_URL = Read-Host 'JDBC de metadatos batch QA aprobado'
$env:PROCUREMENT_BASE_URL = Read-Host 'URL base efectiva de Procurement para esta prueba'
$env:APP_DATASOURCE_URL = Read-Host 'JDBC efectivo de ASI para esta prueba'
$env:BATCH_DATASOURCE_URL = Read-Host 'JDBC efectivo de metadatos batch para esta prueba'
$env:PROCUREMENT_DOCUMENT_PATH = '/api/v1/document'
$env:APP_DIAGNOSTICS_ENABLED = 'true'
$env:APP_ADMIN_ENABLED = 'false'
$env:APP_ENDPOINTS_OPERATIONS_ENABLED = 'true'
$env:ARTIKOS_SOURCE_MODE = 'local-xml'
$env:ARTIKOS_CONFIRM_ENABLED = 'false'
$env:ARTIKOS_RESULT_ENABLED = 'false'
$env:PROCUREMENT_HNR_ENABLED = 'true'
$env:PROCUREMENT_CLIENT_ENABLED = 'false'
$env:PROCUREMENT_INTEGRATION_ENABLED = 'false'
$archivoBatch = Read-Host 'Ruta del XML QA autorizado para el batch'
$env:ARTIKOS_SOURCE_LOCAL_XML_PATH = (Get-Item -LiteralPath $archivoBatch).FullName
$env:ARTIKOS_SOURCE_LOCAL_XML_PATH = ([Uri]$env:ARTIKOS_SOURCE_LOCAL_XML_PATH).AbsoluteUri
mvn spring-boot:run '-Dspring-boot.run.profiles=local' '-Dspring-boot.run.arguments=--server.address=127.0.0.1 --spring.config.location=file:./.local-hnr/application-local.properties'
```

El guard exige al menos un perfil Spring activo y solo admite `local` o `qa`.
También exige `local-xml`, ambos envíos Artikos apagados, habilitación HNR
explícita y las tres coincidencias de destinos. Los perfiles, por sí solos, no
habilitan HNR. Preview y POST individual requieren además
`app.diagnostics.enabled=true`. Mantener esta instancia en loopback.

## Preview y POST individual

Desde otra terminal, seleccionar XML 885 y 886 autorizados, de la empresa del
perfil indicado. Ajustar cada índice al documento dentro de su XML. Los RUT,
folios, cuentas e ítems sintéticos de las pruebas automatizadas pueden no
existir en los maestros QA.

```powershell
$base = 'http://127.0.0.1:8080'
$perfil = 'VIDA'  # Usar GENERALES cuando corresponda al documento autorizado.
$xml885 = Read-Host 'Ruta del XML QA con la boleta 885'
$xml886 = Read-Host 'Ruta del XML QA con la boleta 886'
$index885 = [int](Read-Host 'Índice base cero de la boleta 885')
$index886 = [int](Read-Host 'Índice base cero de la boleta 886')
$body885 = @{profile=$perfil; documentIndex=$index885; rawXml=(Get-Content -LiteralPath $xml885 -Raw)} | ConvertTo-Json -Compress
$body886 = @{profile=$perfil; documentIndex=$index886; rawXml=(Get-Content -LiteralPath $xml886 -Raw)} | ConvertTo-Json -Compress
$diag = "$base/api/v1/dev/procurement/documents"
Invoke-RestMethod -Method Post -Uri "$diag/preview" -ContentType 'application/json; charset=utf-8' -Body $body885 | ConvertTo-Json -Depth 20
Invoke-RestMethod -Method Post -Uri "$diag/preview" -ContentType 'application/json; charset=utf-8' -Body $body886 | ConvertTo-Json -Depth 20
```

Revisar una cabecera, una línea por distribución en orden XML, campos
pendientes en nulo y los valores originales de Artikos. Preview consulta
ITEM_DET en lectura. El POST individual llama al cliente Procurement y devuelve
el resultado mediante el contrato existente de diagnóstico.

Para el POST individual, detener la primera instancia y reiniciarla desde la
terminal de configuración con `$env:PROCUREMENT_CLIENT_ENABLED = 'true'` y
`PROCUREMENT_INTEGRATION_ENABLED=false`, usando el mismo comando Maven. El
propietario ejecuta cada POST solo después de aprobar su preview.

```powershell
$r885 = Invoke-RestMethod -Method Post -Uri "$diag/test" -ContentType 'application/json; charset=utf-8' -Body $body885
$r885 | ConvertTo-Json -Depth 10
$r886 = Invoke-RestMethod -Method Post -Uri "$diag/test" -ContentType 'application/json; charset=utf-8' -Body $body886
$r886 | ConvertTo-Json -Depth 10
# Repetir únicamente una boleta aceptada, después de comprobar sus filas en ASI QA.
$duplicate = Invoke-RestMethod -Method Post -Uri "$diag/test" -ContentType 'application/json; charset=utf-8' -Body $body885
$duplicate | ConvertTo-Json -Depth 10
```

Registrar HTTP, código funcional, mensaje y conteo de filas con identificadores
sanitizados. Ante un rechazo, registrar la respuesta como evidencia. Un
duplicado puede aparecer como `NOK` en `/test` porque muestra la aceptación
directa del POST. El flujo general usa `ProcurementResultMapper` y lo trata como
OK idempotente. Confirmar que la repetición no agrega filas.

## Batch y NOMFACTRES local

Usar una nómina HNR autorizada y un número de nómina QA aún no procesado para
probar el envío. Una nómina ya registrada como OK puede omitirse por la política
de reproceso. El origen local consume un archivo por arranque. Reiniciar si
se cambia de XML o se prepara otra prueba. Activar
`$env:PROCUREMENT_INTEGRATION_ENABLED = 'true'` y reiniciar con el comando
Maven anterior, manteniendo `PROCUREMENT_CLIENT_ENABLED=true` y ambos flags
Artikos en `false`. El batch escribe `CONTROL_NOMINA` y metadatos en QA.

```powershell
$batch = "$base/api/v1/nominas/batch"
$body = @{profile=$perfil; maxNominas=1; dryRun=$false} | ConvertTo-Json -Compress
$job = Invoke-RestMethod -Method Post -Uri "$batch/start" -ContentType 'application/json' -Body $body
$jobId = $job.jobExecutionId
Invoke-RestMethod -Uri "$batch/$jobId"
# Repetir la consulta de estado hasta que el job termine.
$numeroNomina = [long](Read-Host 'Numero_Nomina del XML ejecutado')
$result = Invoke-RestMethod -Uri "$batch/$jobId/results/$numeroNomina"
$result | Select-Object status,totalDocuments,totalOk,totalNok,totalDistribuciones
$result.nomfactresXml | Set-Content -LiteralPath logs/hnr-qa-nomfactres.xml -Encoding utf8
```

Revisar `DocFolio` contra `Id_Documento`, RUT original, fallback 885/886 con
`Tipo_ERP` vacío, `Monto_Total`, estado y cantidades OK/NOK. La lectura de
resultados recupera el XML local. Las rutas Artikos `/confirm` y
`/result/test` ejecutan operaciones remotas y quedan fuera de este procedimiento.

## Consultas de verificación (solo lectura)

Ejecutar en QA. Confirmar primero con el diccionario los nombres físicos y
componentes de la clave en el esquema que usa Procurement. Los nombres del
contrato JSON no prueban que esas sean las columnas físicas.

```sql
SELECT table_name, column_name, data_type, nullable
FROM all_tab_columns
WHERE owner = UPPER(:owner_qa)
  AND table_name IN ('HNR_DOCUMT', 'HNR_DOCUMT_DET', 'HNR_DOCUMT_DET_RUT')
ORDER BY table_name, column_id;

SELECT c.table_name, c.constraint_type, k.position, k.column_name
FROM all_constraints c
JOIN all_cons_columns k
  ON k.owner = c.owner AND k.constraint_name = c.constraint_name
WHERE c.owner = UPPER(:owner_qa)
  AND c.table_name IN ('HNR_DOCUMT', 'HNR_DOCUMT_DET', 'HNR_DOCUMT_DET_RUT')
  AND c.constraint_type IN ('P', 'U', 'R')
ORDER BY c.table_name, c.constraint_name, k.position;

-- Conectado al esquema ASI QA, si el diccionario confirma estos nombres.
SELECT cod_empres, num_periodo, num_rut, num_dochon, cod_cuenta,
       mto_totl_hnr, mto_retn_hnr, mto_neto_hnr
FROM hnr_documt
WHERE cod_empres = :empresa AND num_periodo = :periodo
  AND num_rut = :rut AND num_dochon = :folio;

-- Si la FK confirmada usa HNR_*; sustituir por los nombres físicos y la FK completa de QA.
SELECT num_lin_dochon, cod_cuenta, cod_ccosto, mto_tot_item, mto_retn_item
FROM hnr_documt_det
WHERE hnr_cod_empres = :empresa AND hnr_num_periodo = :periodo
  AND hnr_num_rut = :rut AND hnr_num_dochon = :folio
ORDER BY num_lin_dochon;

SELECT job_execution_id, numero_nomina, status, total_documents, total_ok,
       total_nok, total_distribuciones
FROM control_nomina
WHERE job_execution_id = :job_id AND numero_nomina = :nomina;
```

Comparar antes del POST, después de la aceptación y después de la repetición.
Si la clave física incluye otro componente, filtrar también por él. Verificar
una cabecera y el número de líneas del preview, con los importes almacenados.

## Evidencia y aceptación pendiente

| Caso automatizado | Resultado esperado |
|---|---|
| Preview CMP, 885, 886 y multidistribución | JSON mapeado, sin invocar al cliente HTTP. |
| HNR apagado, perfil productivo, modo remoto, envíos Artikos o destinos discordantes | HTTP 400 antes de lookup y POST. |
| Índice o perfil inválido, XML roto, tipo desconocido | HTTP 400 sin envío. |
| HTTP mock de aceptación, rechazo, duplicado y 500 | OK, NOK, OK idempotente y error técnico bajo la política existente. |
| Contrato HTTP y NOMFACTRES | Líneas completas, valores originales con ceros y nulos, folios y conteos OK/NOK. |
| Regresión CMP | Las tres comparaciones de JSON completo usan las referencias existentes. |

Ejecutadas las pruebas enfocadas con Java 17 mediante
`mvn -B '-Dtest=ProcurementDiagnosticRoutesTest,ProcurementHnrIntegrationTest,ProcurementDiagnosticControllerTest,ProcurementHnrPreparationTest' test`.
Esa ejecución aprobó 32 pruebas. `mvn -B clean verify` con Java 17 aprobó
266 pruebas sin fallos, errores ni omisiones y generó el JAR. La suite incluyó
las tres comparaciones de JSON CMP completo.

- [ ] Preview 885 y 886 con datos QA autorizados y cuentas homologadas.
- [ ] Inspeccionar payload, probar POST individual y registrar aceptaciones/rechazos.
- [ ] Confirmar cabecera, detalles y duplicidad con consultas ASI QA.
- [ ] Ejecutar batch local y conservar evidencia sanitizada del NOMFACTRES local.
- [ ] Confirmar en Procurement la cuenta y su tipo, claves `CON_*` y `GRL2_*`, `FEC_COMPRB`, BH/BHE, `HNR_DOCUMT_DET_RUT` y la aceptación de nulos restantes. Ver [matriz HNR](../procurement-mapping.md#mapping-hnr-issues-42-y-33).
- [ ] Confirmar en #32 la semántica de neto/líquido y en una validación Artikos autorizada la aceptación de `DocTipoDoc` y `Monto`. La generación local no demuestra aceptación remota.
