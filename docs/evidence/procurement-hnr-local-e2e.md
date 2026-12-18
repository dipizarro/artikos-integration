# Procurement HNR en local y QA (#34)

Las pruebas de fábrica reportaron persistencia HNR exitosa en Procurement y
ASI tras las correcciones del folio interno y la precisión decimal de
`PCT_RETN` en Procurement. Las pruebas automatizadas de este documento
usan XML sintético, ASI simulado y HTTP simulado. La aceptación de NOMFACTRES
HNR por Artikos queda pendiente de validación real.

## Escenarios HNR

Usar el [procedimiento compartido de replay local CMP/HNR](../artikos-replay-local.md)
para usar las mismas propiedades que CMP, arrancar la aplicación, ejecutar el batch y
recuperar NOMFACTRES. La familia se detecta desde el XML. El preview y el POST individual son diagnósticos opcionales
del mismo procedimiento. Antes de cualquier POST real, verificar
operacionalmente que Procurement y ambas conexiones Oracle compartidas apunten a QA.

### Replay de varias nóminas

El [replay de directorios](../artikos-replay-local.md#replay-de-directorio-cmphnr)
permite procesar CMP y HNR secuencialmente bajo un mismo perfil Artikos.
El responsable reportó la aprobación funcional del mapping HNR en ASI QA
antes de esta revisión.
La prueba `ProcurementLocalDirectoryReplayTest` crea dos nóminas CMP y
una HNR sintéticas, usa H2 para control y metadata batch, y simula
las homologaciones ASI y el transporte HTTP. El primer job termina
`COMPLETED` con tres registros de control OK, seis POST aceptados, tres
XML NOMFACTRES y metadata por nómina y job. El segundo job vuelve a
recorrer la carpeta con `maxNominas=2`, registra dos nuevos resultados
OK y omite los POST por idempotencia. Las capturas anteriores se conservan.
No hay llamadas SOAP. Las pruebas de fuente verifican agotamiento,
orden, patrón, selección vacía, XML inválido, número inválido o duplicado
y destinatario incompatible.

Resultado de `mvn -B clean verify` con Java 17 para esta revisión:
347 pruebas, cero fallos, errores u omisiones y JAR generado. Esta
evidencia corresponde a la ejecución automatizada. La prueba masiva real
en QA queda por ejecutar mediante el procedimiento local.

Una ejecución de fábrica anterior superó la validación de `PCT_RETN` con el valor
temporal y exigió informar `HNR_DOCUMT_DET_RUT`. Se confirmó un único objeto
por documento, con el RUT numérico del proveedor en ambos campos y vigencia
`V`, siguiendo el criterio de CMP.

Las pruebas de fábrica anteriores usaron un porcentaje temporal. La regla
aprobada en #32 lo sustituye por la tasa institucional decimal para RET
y cero para EXE. El guard de pruebas sigue activo.

| Escenario | Resultado a comprobar |
|---|---|
| Boleta 885 | Una cabecera y una línea. El ejemplo EXE usa cero en ambos importes de retención y en `PCT_RETN`. |
| Boleta 886 | El ejemplo RET copia `Documento.Monto_IVA` a la cabecera y al único detalle. |
| Cero o múltiples distribuciones | Contar todas las conciliaciones. El documento queda NOK de mapping sin POST; los siguientes documentos se procesan. |
| POST individual en QA | Registrar HTTP, código funcional y mensaje. Conservar los rechazos como evidencia del contrato con datos sanitizados. |
| Duplicidad en QA | Repetir una boleta aceptada y verificar que ASI conserva un solo conjunto de filas. El diagnóstico refleja la aceptación directa del POST. El batch aplica la política de OK idempotente. |
| NOMFACTRES local | Comparar `DocFolio` con `Id_Documento`, RUT original, fallback 885/886 con `Tipo_ERP` vacío, `Monto_Total`, estado y conteos OK/NOK. |

Para conservar evidencia de un caso HNR, activar la
[captura local compartida](../procurement-integration.md#captura-local-de-payloads-cmp-y-hnr).
En la carpeta de la nómina, buscar el ID del documento y correlacionar por
UUID. Comparar el `-request.json` con el XML de origen y usar el estado HTTP
de la metadata y el cuerpo de respuesta para identificar un duplicado o un
rechazo. Conservar o compartir únicamente evidencia sanitizada. Si solo se
ejecutó preview, inspeccionar el `-preview.json` correspondiente.

Referencias de JSON sintético verificadas en pruebas:
[885 EXE](../../src/test/resources/samples/procurement/hnr-885.json) y
[886 RET](../../src/test/resources/samples/procurement/hnr-886.json).

## Consultas de verificación (solo lectura)

Usar las [consultas HNR de solo lectura](../sql-queries.md#persistencia-hnr-en-asi-qa)
para confirmar columnas y claves, contrastar cabecera, detalles y análisis
RUT, y verificar el mismo conjunto de filas ante un duplicado. El log de
un POST o la respuesta de preview por sí solos no acreditan persistencia.

## Evidencia y aceptación pendiente

| Caso automatizado | Resultado esperado |
|---|---|
| Preview 885 y 886 | JSON mapeado con una línea y el mismo importe de retención en cabecera y detalle, sin invocar al cliente HTTP. |
| Tipo documental y glosa HNR | 885 y 886 informan `BHE` en cabecera y una glosa de hasta 30 caracteres en cada línea, aun con `Tipo_ERP` e `ItemDescription` vacíos. La raíz informa `HNR`. |
| Glosa de cabecera HNR | 885 y 886 componen la glosa con `BHE`, número y proveedor, aun con `Observacion` vacía. El límite es de 40 caracteres en cabecera y 30 en línea. |
| Tipo de cambio HNR | Todas las líneas informan `VAL_TIP_CAMBIO` desde `procurement.mapping.val-tip-cambio`, con valor por defecto `1`. Las pruebas verifican también un valor configurado sin alterar los importes. |
| Vigencia y descuento HNR | 885 y 886 informan `A_IND_VIGE=V` en cabecera y en cada línea. Cada línea transmite `procurement.mapping.pct-dscnto`, con valor por defecto `0`. Las pruebas cubren un valor configurado y comprueban que los importes se conservan. |
| Retención institucional HNR | El fixture RET transmite `15.25` como tasa simulada. EXE transmite `0` y usa su propio ítem homologado. |
| Cantidad de distribuciones HNR | Preview y test rechazan el XML con más de una distribución. El procesamiento batch marca NOK los documentos con cero o múltiples distribuciones y envía el siguiente documento válido. |
| Análisis RUT HNR | 885 y 886 informan un objeto `HNR_DOCUMT_DET_RUT` por documento. `HNR_NUM_RUT` y `NUM_RUT` coinciden con el RUT numérico de cabecera y `A_IND_VIGE` es `V`. |
| Fecha de comprobante HNR | 885 y 886 informan `HNR_DOCUMT.FEC_COMPRB` a partir de `Cabecera.Fecha_Nomina`, con la misma normalización que CMP. Los snapshots verifican el valor y las demás fechas del payload. |
| HNR con perfil productivo, modo remoto o envíos Artikos activos | HTTP 400 antes de lookup y POST. |
| Índice o perfil inválido, XML roto, tipo desconocido | HTTP 400 sin envío. |
| HNR en el batch | El flag general selecciona el procesador real o simulado. Con `dryRun`, el batch usa la simulación. |
| HTTP mock de aceptación, rechazo, duplicado y 500 | OK, NOK, OK idempotente y error técnico bajo la política existente. |
| Contrato HTTP y NOMFACTRES | Líneas completas, valores originales con ceros y nulos, folios y conteos OK/NOK. |

| Nivel de evidencia | Alcance verificado |
| --- | --- |
| Pruebas unitarias y de contrato | Mapper, fechas, glosas, análisis RUT, serialización, snapshots y preservación de ceros, nulos e importes con fixtures. |
| Integración simulada | HTTP simulado y mocks de ASI/Artikos. Routing y guard, continuidad, duplicados, CONTROL_NOMINA, NOMFACTRES consolidado y capturas locales. Incluye regresión CMP. |
| Prueba de fábrica reportada por el responsable | Documentos HNR insertados en QA. Evidencia por reporte del responsable; esta revisión no repitió el POST. |
| Validación visual en ASI reportada por el responsable | Documentos visibles en ASI QA. No se incorporaron filas, capturas reales ni pantallas a la documentación. |
| Validación remota pendiente | Ciclo Artikos autorizado y aceptación de NOMFACTRES HNR, con decisiones de tipo y monto. |

En la revisión preliminar de #35 se ejecutó `mvn -B clean verify` con Java
17 sobre una copia aislada del commit Adapter
`e3ef2ebd917c22a7802effc9dcb68267fc057514`. Resultado: **315 pruebas,
0 fallos, 0 errores y 0 omitidas**, `BUILD SUCCESS` y JAR generado.
El build usó la configuración versionada y servicios simulados.

### Regresión de la regla de retención de #32

`mvn -B clean verify` con Java 17 aprobó **329 pruebas**, con cero fallos,
errores u omisiones. El build generó el JAR e incluyó la regresión CMP.

La consulta se ejercitó contra H2 con datos sintéticos para verificar la
precisión decimal, las dos vigencias y la exigencia de una fila única con
tasa informada. Se simuló un error de conectividad. Las pruebas batch con
HTTP simulado cubren una nómina mixta RET y EXE,
reutilización de la tasa o de su fallo, y un cambio de tasa entre nóminas.
Los documentos con retención nula o negativa quedan NOK y carecen de POST.
Los documentos EXE se procesan sin consultar la tasa, incluso cuando
esa consulta falla para los RET de la misma nómina.

En fábrica se reportó que ASI persistía `PCT_RETN` y que
`MTO_RETN_ITEM` quedaba en cero en documentos RET. La regresión reproduce
el caso con datos sintéticos y verifica el payload corregido:

| Dato | Entrada o valor esperado |
|---|---|
| `Documento.Monto_IVA` | `44985` |
| `Distribucion.Monto_IVA` | `0` |
| `Documento.Monto_Total` y `Distribucion.Monto_Total` | `294985` |
| `MTO_RETN_HNR` y `MTO_RETN_ITEM` | `44985` |
| `TSA_HNRR` y `PCT_RETN` | `15.25` |
| Filtro `ITEM_DET.COD_IMPSTO` | `RET` |

El snapshot 886 refleja el nuevo origen de `MTO_RETN_ITEM`. Las pruebas
comprueban que el ítem proviene del lookup con RET o EXE según el
documento. Queda pendiente verificar en ASI QA la persistencia del importe
corregido y las homologaciones EXE por cuenta. Ver
[consultas de solo lectura](../sql-queries.md#persistencia-hnr-en-asi-qa).

Se contrastó el [commit de Procurement en main](https://github.com/dipizarro/procurement-main/commit/0e3ba79fd8795dfdf7ec6a12704a6c24c68d1809):
[#1](https://github.com/dipizarro/procurement-main/issues/1) corrige la
generación de folio ante nulos y [#2](https://github.com/dipizarro/procurement-main/issues/2)
conserva el decimal de `PCT_RETN`. El éxito de las pruebas de fábrica
reportadas es evidencia QA. La certificación de todos los casos del contrato
y la liberación productiva quedan pendientes.

### Alcance de aceptación de #35

Esta revisión completa la documentación preliminar de CMP/HNR, tipos
confirmados, reutilización de ITEM_DET, reglas de importes y retención
implementadas, restricciones y evidencia sanitizada. El cierre financiero
de #32, la certificación remota de #34 y el cierre formal de #35 y de la
épica #27 siguen pendientes. Ver la
[matriz de decisiones de liberación](../procurement-mapping.md#definiciones-pendientes-para-liberar-hnr).

- [ ] Inspeccionar el payload de 885 y 886 con datos QA autorizados y cuentas homologadas.
- [x] Verificar la persistencia HNR en la prueba de fábrica reportada.
- [ ] Confirmar cabecera, detalles y duplicidad con consultas ASI QA.
- [x] Verificar el NOMFACTRES local con datos sintéticos y conservar un ejemplo sanitizado.
- [ ] Confirmar en Procurement la cuenta y su tipo, claves `CON_*` y `GRL2_*` y la aceptación de nulos restantes. Ver [matriz HNR](../procurement-mapping.md#mapping-hnr-issues-42-y-33).
- [x] Implementar el origen aprobado de `PCT_RETN` para retención positiva y cero.
- [x] Copiar la retención de cabecera al detalle y rechazar cardinalidades inválidas.
- [ ] Verificar la tasa institucional y la homologación EXE en ASI QA.
- [ ] Resolver en #32 la retención nula o negativa y la semántica de neto/líquido. Confirmar en una validación Artikos autorizada la aceptación de `DocTipoDoc` y `Monto`.

## Fecha de comprobante HNR

Una ejecución real llegó a la persistencia tras la corrección de folios en
Procurement y Oracle rechazó el insert con
`ORA-01400: cannot insert NULL into ("ASI"."HNR_DOCUMT"."FEC_COMPRB")`.
La regla confirmada usa `Cabecera.Fecha_Nomina` como fecha de comprobante,
tal como en CMP. El mapper HNR convierte, por ejemplo, `2026-11-26 10:00:00`
en `2026-11-26` mediante `ProcurementDateMapper`. La fecha de emisión y
la de vencimiento conservan sus fuentes. Una prueba de fábrica posterior
reportó persistencia exitosa.

## Validación de NOMFACTRES HNR

La referencia versionada [NOMFACTRES CMP](nomfactres-sample-sanitized.xml)
muestra la estructura `Message/Respuesta`, con una cabecera de conteos y
un elemento `Doc` por documento. Se verificó esa estructura para HNR y se
contrastó el empaquetado con `ArtikosResultadoSoapRequestBuilder`, que
escapa el XML consolidado dentro de `MsgXmlDocument` al enviar. El
[ejemplo HNR sanitizado](nomfactres-hnr-sample-sanitized.xml) usa el caso
sintético éxito → rechazo. Su fecha de mensaje es ilustrativa.

| Campo | Regla existente verificada |
| --- | --- |
| `DocFolio` | `Id_Documento` de Artikos. |
| `DocRutProveedor` | RUT original, incluido guion y dígito verificador. |
| `DocTipoDoc` | `Tipo_ERP` si está informado. Con `Tipo_ERP` vacío, usa `Tipo_Documento` (885 o 886 en HNR). Se conserva la normalización existente de alias CMP. |
| `Monto` | `Monto_Total` del XML, incluso cuando difiere de `Monto_Neto`. |
| `DocEstado` | OK para éxito o duplicado reconocido. NOK para rechazo o error individual controlado. |
| `DocDescEstado` | Detalle del resultado, compactado, truncado y escapado al generar el XML. |

`ProcurementResultMapper` traduce los resultados funcionales.
`ProcurementDocumentProcessingService` conserva el orden y continúa
después de un error individual controlado. `ResultadoDocumento` resuelve
los valores de origen y `NominaProcessingService` consolida una nómina.
`NominaResultXmlService` genera un solo XML y el writer conserva las
reglas existentes de `CONTROL_NOMINA`. `ArtikosSoapClient` reutiliza
ese XML cuando hay envío, con su política de reintentos existente.

Con dos documentos se probaron éxito → éxito, éxito → duplicado,
duplicado → éxito, ambos duplicados, éxito → rechazo, rechazo → éxito,
ambos rechazados, error de mapping → éxito y HTTP 500 → éxito. Cada caso
verifica el XML parseado, los documentos en orden, los conteos y una única
captura NOMFACTRES sin SOAP en modo local. Los casos de rechazo reconstruyen
el texto con `&`, `<`, `>` y comillas al parsear el XML. El transporte
SOAP simulado cubre el enmascarado de tokens, correlación de respuestas en
reintentos y timeout sin respuesta.

La regresión indicada en esta evidencia incluye CMP, las restricciones
del guard HNR y el comportamiento de `CONTROL_NOMINA`.

**Pendientes de confirmación con Artikos.** Confirmar si HNR debe reportar
885/886 o BHE en `DocTipoDoc`, y si `Monto` debe representar el monto bruto
o el líquido. La evidencia verifica el comportamiento actual del Adapter.
Para repetir la captura sin enviar, usar el
[procedimiento de captura Artikos](../artikos-replay-local.md#captura-local-de-operaciones-soap-artikos).
La captura comparte infraestructura con NOMFACTERP y NOMFACTCONFIR. En
replay HNR solo existe el XML consolidado de NOMFACTRES y su metadata.
NOMFACTERP y NOMFACTCONFIR se probaron con HTTP simulado. El guard mantiene
HNR en los entornos de prueba con XML local y Artikos outbound deshabilitado.

## Continuidad e idempotencia de la nómina

### Evidencia de ejecución local

La última ejecución con duplicado identificada en el log local fue el
`jobExecutionId=127`, el 3 de diciembre de 2026 a las 12:29. La cabecera del
XML local declaró dos documentos y el procesador registró ambas secuencias y
dos POST con respuesta de Procurement. El estado previo `NOK` en
`CONTROL_NOMINA` permitió reprocesar la nómina.

| Secuencia en el XML | HTTP | `statusCode` | Resultado registrado |
| --- | --- | --- | --- |
| 1 | 400 | -90 | Rechazo funcional, `NOK`. |
| 2 | 400 | -20 | Duplicado reconocido, `OK` idempotente. |

Las dos solicitudes llegaron a Procurement, lo que confirma que se completó
el mapping de ambos documentos. El job y el step terminaron `COMPLETED`, sin
excepciones no controladas en la traza y con `readCount=1`, `writeCount=1` y
`rollbackCount=0`. Estos contadores corresponden a una nómina.
`CONTROL_NOMINA` registró `NOK` con 2 documentos, 1 OK y 1 NOK.
El writer registró un resultado en `BatchResultStore`. Según el flujo, ese
resultado ya incorpora el NOMFACTRES generado. El XML completo no aparece
en el log. El replay local omitió la confirmación y el envío a Artikos.

En una ejecución anterior (`jobExecutionId=120`), ambas secuencias
registraron errores de mapping controlados. Se consolidaron 2 NOK sin POST y
el job terminó `COMPLETED`. En el job 126, ambos documentos llegaron a
Procurement y recibieron HTTP 400 con código `-90`.

La ejecución con duplicado que se pudo correlacionar lo ubica en la segunda
secuencia. Para identificar la causa del incidente reportado se requiere el
ID o la ventana horaria de la ejecución en que se observó un duplicado en la
primera secuencia, con la traza de ambas secuencias desde la lectura hasta el
cierre del job. El cuerpo sanitizado o la traza de Procurement permitirían
confirmar el motivo exacto de cada respuesta y contrastar ambos POST.

### Comparación con `main`

Los componentes compartidos del flujo no tienen diferencias frente a
`origin/main` (`506cc19f2a09450f9fd397968c59629b9839f8d5`). El
`ArtikosNominaItemProcessor` y `NominaReprocessingPolicyService` deciden si
se reprocesa la nómina según el control previo. Cuando corresponde procesar,
`NominaProcessingService` delega en `ProcurementDocumentProcessingService`,
que recorre sus documentos. `ProcurementIntegrationService` mapea y envía
cada documento con `ProcurementClient`. `ProcurementDuplicateDetector` y
`ProcurementResultMapper` aplican la misma política de éxito y duplicados.
Los errores individuales de mapping o técnicos controlados quedan como
`NOK` en el recorrido. Al finalizar, `NominaProcessingService` consolida
los resultados, `NominaResultXmlService` genera un XML por nómina y
`ArtikosNominaResultItemWriter` actualiza los contadores a través de
`ControlNominaService`.

En esta rama HNR agrega su transformación y conserva el guard de pruebas.
Los errores fatales de nómina, infraestructura o comunicación con Artikos
siguen la política compartida. La revisión de continuidad no requirió
cambios en código productivo.

### Reproducción automatizada

`ProcurementHnrIntegrationTest` usa dos documentos sintéticos (885 y 886),
el processor y writer compartidos, HTTP simulado y mocks para Oracle y
Artikos. El duplicado reproduce el cuerpo informado con HTTP 400 y código
`-20`. La aceptación reproduce HTTP 201 y código `0`.

| Respuestas o resultados en orden | POST por secuencia | Estado por documento | OK / NOK | Nómina y `CONTROL_NOMINA` |
| --- | --- | --- | --- | --- |
| Duplicado → éxito | 1, 2 | OK idempotente, OK | 2 / 0 | OK |
| Rechazo funcional → éxito | 1, 2 | NOK, OK | 1 / 1 | NOK |
| Error de mapping → éxito | 2 | NOK, OK | 1 / 1 | NOK |
| HTTP 500 → éxito | 1, 2 | NOK, OK | 1 / 1 | NOK |
| Éxito → duplicado | 1, 2 | OK, OK idempotente | 2 / 0 | OK |
| Duplicado → duplicado | 1, 2 | OK idempotente, OK idempotente | 2 / 0 | OK |
| Rechazo funcional → rechazo funcional | 1, 2 | NOK, NOK | 0 / 2 | NOK |

Cada caso verifica el folio y orden de los POST, los dos resultados
individuales, los contadores de control y un solo NOMFACTRES con ambos
documentos. El XML conserva los identificadores e importes de origen y
queda disponible localmente sin confirmación ni envío remoto.

La regresión indicada en esta evidencia incluye las comparaciones de
snapshots CMP y HNR.
