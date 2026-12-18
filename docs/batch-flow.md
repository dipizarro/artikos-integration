# Flujo Batch

## Inicio

El flujo inicia con:

```http
POST /api/v1/nominas/batch/start
```

Request tipico:

```json
{
  "profile": "VIDA",
  "maxNominas": 1000,
  "dryRun": false
}
```

La respuesta es inmediata e incluye `jobExecutionId`, `jobName`, `status`, `profile`, `maxNominas` y `dryRun`.

`maxNominas` es un limite operativo de seguridad. No representa la cantidad esperada de nominas ni la condicion principal de termino del proceso.

## Job

- Job: `nominaDocumentosContablesJob`
- Step real: `processNominaDocumentosStep`
- Chunk real recomendado: `atk.batch.real.chunk-size=1`

## Flujo operacional

1. `ArtikosNominaItemReader` obtiene nominas desde la fuente configurada en `artikos.source.mode`.
2. En modo `remote`, consulta Artikos con `NOMFACTERP`.
3. En modo `local-xml`, lee una nómina desde `artikos.source.local-xml-path` o un conjunto desde `artikos.source.local-xml-directory` y `artikos.source.local-xml-pattern`. Valida el conjunto antes del procesamiento y entrega un archivo por cada lectura.
4. Si Artikos retorna una nomina, el reader la entrega como un item del step.
5. Si Artikos responde `No hay nominas para procesar` o se agota la selección local, el reader retorna `null` y el step termina normalmente.
6. Si se alcanza `maxNominas`, el reader retorna `null`, registra el limite alcanzado y el step termina normalmente.
7. `ArtikosNominaItemProcessor` registra `CONTROL_NOMINA` en `PROCESSING`.
8. Si `dryRun=false` y el modo es `remote`, se confirma recepcion con `NOMFACTCONFIR`.
9. En modo `local-xml`, se omite `NOMFACTCONFIR` aunque `artikos.confirm.enabled=true`.
10. `NominaProcessingService` procesa todos los documentos reales de la nomina. Por defecto usa validaciones locales; si `procurement.integration.enabled=true`, envia cada documento a Procurement `POST /api/v1/document`.
11. `NominaResultXmlService` genera el XML `NOMFACTRES`.
12. `ArtikosNominaResultItemWriter` envia `NOMFACTRES` si `dryRun=false`, `artikos.result.enabled=true` y el modo es `remote`.
13. En modo `local-xml`, se genera `NOMFACTRES` pero no se envia a Artikos.
14. `CONTROL_NOMINA` se actualiza con `OK`, `NOK` o `ERROR`.
15. `BatchResultStore` mantiene resultados en memoria para consultas operacionales del job.

## Termino del reader

La condición principal de término es la respuesta funcional de Artikos
indicando que no hay más nóminas disponibles o el agotamiento de archivos
locales. El límite `maxNominas` protege contra ejecuciones demasiado largas.

La propiedad `atk.batch.default-max-nominas` define el valor por defecto cuando el request no lo informa. La propiedad `atk.batch.max-nominas-per-run` define el maximo permitido por ejecucion. Puede sobreescribirse por request para pruebas o ventanas operativas acotadas, siempre dentro del limite configurado.

## Unidad de procesamiento

La unidad principal del batch real es la nomina. Una nomina puede contener una cantidad variable de documentos, conciliaciones y distribuciones.

Los totales de `ResultadoNomina` se calculan dinamicamente desde el XML recibido:

- `totalDocuments`: cantidad real de documentos.
- `totalOk`: documentos procesados sin observaciones locales o aceptados por Procurement.
- `totalNok`: documentos rechazados por reglas funcionales locales o por `statusCode!=0` de Procurement.
- `totalConciliaciones`: suma real de conciliaciones.
- `totalDistribuciones`: suma real de distribuciones.

## Procesamiento documental

El procesamiento documental se resuelve por `DocumentProcessingService`:

- `procurement.integration.enabled=false`: se usa `SimulatedDocumentProcessingService`, que conserva las validaciones locales existentes.
- `procurement.integration.enabled=true`: se usa `ProcurementDocumentProcessingService`, que llama Procurement una vez por documento.

La respuesta funcional de Procurement se interpreta asi:

- `statusCode=0`: documento `OK`.
- `statusCode=-20`: documento `OK` idempotente.
- `statusCode!=0` distinto a duplicado: documento `NOK`, sin fallar el job.

La familia se enruta desde `Tipo_Documento` al mapper CMP o HNR. Los
rechazos y errores individuales Procurement controlados quedan `NOK` y
el processor continúa. El resultado de la nómina incluye todos los
documentos. Los fallos fatales de nómina, infraestructura o Artikos
siguen la [política de errores](error-handling.md).

## Dry run

Con `dryRun=true`, el servicio consulta Artikos y procesa siempre con la ruta simulada/local, aunque `procurement.integration.enabled=true`. No confirma recepcion, no envia resultado y no llama Procurement. Este modo sirve para validar parsing, reglas internas y resumen batch sin alterar estado en Artikos ni en sistemas externos.

## Modo local XML

HNR requiere perfiles Spring `local` y/o `qa`, origen `local-xml` y
`artikos.confirm.enabled=false` y `artikos.result.enabled=false`. Ver el
[procedimiento compartido](artikos-replay-local.md).

`artikos.source.mode=local-xml` permite validar el pipeline técnico
usando uno o varios XML locales como fuente. Cada step tiene su propia
instancia de la fuente y el recorrido comienza desde el primer archivo
ordenado por nombre en cada ejecución. La selección completa se valida
antes del procesamiento, incluidos duplicados de `Numero_Nomina` y
compatibilidad entre `Msg_To` y perfil. Los errores de lectura hacen
fallar el job. Este modo omite las tres operaciones SOAP reales. Si
Procurement está habilitado, puede llamarlo para documentos nuevos o
reprocesables. Los resultados y capturas se identifican por job y nómina.

Detalle operativo en `docs/local-e2e-testing.md`.

## Errores funcionales

Los rechazos SOAP con `MsgStatus=1` se tratan como errores funcionales. El detalle devuelto por Artikos se conserva en la respuesta del endpoint o en `CONTROL_NOMINA.ERROR_MESSAGE`, segun el punto del flujo.

## Estados Artikos relevantes

- `NOMFACTCONFIR` requiere nomina en estado `En Integracion`.
- `NOMFACTRES` requiere nomina en estado `Recibida`.

Una nomina puede seguir apareciendo en `NOMFACTERP` aunque no este lista para confirmacion o resultado.
