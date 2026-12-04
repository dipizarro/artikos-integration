# Procurement CMP mapping

## Clasificacion de familia documental (Issue #28)

`ArtikosDocumentFamilyResolver` clasifica exclusivamente `DocumentoContable.tipoDocumento()`:
`33/34/56/61 -> CMP` y `885/886 -> HNR`. Rechaza documentos nulos, tipos ausentes
o desconocidos con `ProcurementMappingException`; no existe fallback a CMP ni a `tipoErp`.
Se eliminan espacios exteriores antes de consultar el catalogo.

Los fixtures `ZSVIDA_Nom15960*.xml`, `ZSVIDA_Nom15965_v2.xml` y
`ZSGRALES_Nom15961_v2.xml` contienen documentos con `Tipo_Documento` 33/34.
Los codigos numericos 56/61 estan contemplados por la normalizacion existente en
`ResultadoDocumento` y por `NominaResultXmlServiceTest`; aun no tienen fixtures XML propios.
El 801 de los fixtures corresponde a referencias, no al tipo del documento contable.
Los aliases ERP (`FEC`, `FCE`, `FC`, `OC`, etc.) no se agregan al catalogo de familia.

885/886 fueron confirmados en una nomina HNR real para #42. El Issue #32 sigue
abierto por definiciones funcionales y monetarias pendientes. Desde #30, `ProcurementIntegrationService` usa
`ProcurementDocumentMapper.toDocumentRequest`, que resuelve la familia y delega CMP
al mapping existente. HNR comparte el cliente HTTP, el lookup ASI y las
conexiones Oracle de CMP. La familia se identifica desde el XML y el batch
usa la habilitación general para ambas familias. Para probar HNR, seguir el
[procedimiento compartido de replay local CMP/HNR](artikos-replay-local.md),
incluida la verificación operacional de los destinos QA antes de cualquier
POST real. El routing productivo conserva el rechazo HNR.
`ArtikosDocumentTypeMapper` (basado en `tipoErp`) y la propiedad
`procurement.mapping.document-type` conservan su uso interno CMP; la propiedad no decide el routing.

## Estado actual

Desde Sprint 9.5 el mapper soporta XML Artikos v2 y consulta homologaciones ASI para completar campos Procurement por linea de distribucion.

Fuentes principales:

- XML Artikos v2: `Tipo_ERP`, `Msg_To`, `USO_IVA`, `Quantity`, fechas, proveedor y distribuciones.
- ASI Oracle: `GRL_MAE_ITEM_DET` por `COD_CUENTA`, `COD_SISTEM` y `COD_IMPSTO`, mas validacion de maestro vigente en `GRL_MAE_ITEM`, para resolver `GRL_COD_ITEM`, `COD_TIP_UNID`, `COD_TIP_CNTA_ITEMS`, `COD_CONTBL`, `COD_SISTEM`, `NUM_PERIODO` y `COD_MONEDA`.
- Properties: constantes operativas como raiz `document-type`, filtro `cod-sistem`, tipo de cambio, descuentos e IVA.

Reglas nuevas:

- Raiz `COD_TIP_DOCUMT` sigue siendo `CMP`.
- `CMP_DOCUMT.COD_TIP_DOCUMT` se obtiene desde `Tipo_ERP`: `FEC/33`, `FCE/34`, `NDC/56`, `ECC/61`.
- `CMP_DOCUMT.COD_EMPRES` se resuelve desde `Msg_To`: `001/ZSGVIDA/ZSVIDA` -> `001`, `002/ZSGRALES` -> `002`; si falta, el mapper falla de forma controlada.
- `CMP_DOCUMT.CODIGO_REC_IVA` se obtiene desde `USO_IVA`; valores permitidos `U`, `R`, `N`; si viene vacio, default `U`.
- `CMP_DOCUMT.COD_MONEDA` se obtiene desde `GRL_MAE_ITEM_DET.COD_MONEDA`.
- `CMP_DOCUMT_DET.NUM_CANTDD` se obtiene desde `Conciliacion.Quantity`; si el tag no viene, se usa `1`.
- `CMP_DOCUMT_DET.GLS_LINEA` se arma como `Tipo_ERP/Numero_Documento Proveedor`.
- Cada distribucion consulta `GRL_MAE_ITEM_DET` por `COD_CUENTA`, `COD_SISTEM=CM` y `COD_IMPSTO`. Si `Monto_Neto > 0`, `COD_IMPSTO=IVA`; si `Monto_Neto = 0`, `COD_IMPSTO=EXE`. Luego valida el maestro vigente en `GRL_MAE_ITEM` usando `COD_EMPRES`, `NUM_PERIODO` y `GRL_COD_ITEM` devueltos por el detalle.
- Si las lineas devuelven distintos `COD_CONTBL`, el mapper falla con `ProcurementMappingException`.

## Alcance Sprint 9.0

Sprint 9.0 implementa el mapper Artikos -> Procurement CMP.

Sprint 9.1 agrega el cliente HTTP configurable para consumir Procurement, pero todavia no lo integra al flujo batch.

Endpoint objetivo futuro:

```http
POST /api/v1/document
```

Decisiones confirmadas:

- Solo se genera `CMP`.
- `HNR` queda fuera de alcance y se envia como `null`.
- No se implementa bulk.
- El alcance inicial no consultaba ASI; desde Sprint 9.5 el lookup ASI queda integrado para homologaciones de item.
- No se modifica el flujo SOAP Artikos.
- No se modifica `NOMFACTRES`.

## Estructura JSON

```json
{
  "COD_TIP_DOCUMT": "CMP",
  "CMP": {
    "CMP_DOCUMT": {},
    "CMP_DOCUMT_DET": [],
    "CMP_DOCUMT_DET_RUT": {}
  },
  "HNR": null
}
```

## Estrategia inicial

La estrategia inicial es uno a uno:

- un `DocumentoContable` Artikos genera un request Procurement CMP;
- cada `DistribucionContable` Artikos genera una linea `CMP_DOCUMT_DET`;
- `CMP_DOCUMT_DET_RUT` se completa con el RUT proveedor y vigencia activa para cumplir el contrato real de Procurement.

## Campo empresa

| Artikos `Msg_To` | COD_EMPRES |
| --- | --- |
| `001`, `ZSGVIDA`, `ZSVIDA` | `001` |
| `002`, `ZSGRALES` | `002` |

No existe fallback por profile para `COD_EMPRES`; si `Msg_To` falta o no esta soportado, el mapper detiene el envio a Procurement con error controlado.

## Campos constantes

| Procurement | Valor |
| --- | --- |
| Raiz `COD_TIP_DOCUMT` | `CMP` |
| `CMP_DOCUMT_DET_RUT.A_IND_VIGE` | `V` |
| `HNR` | `null` |

Aunque Artikos trae `Tipo_Documento` y `Tipo_ERP`, para esta integracion la raiz indica el tipo de payload `CMP`, mientras `CMP_DOCUMT.COD_TIP_DOCUMT` identifica el tipo interno `FEC`.

## Campos directos desde Artikos

| Artikos | Procurement | Regla |
| --- | --- | --- |
| `Documento.Rut_Proveedor` | `CMP_DOCUMT.NUM_RUT` | RUT sin digito verificador. Ejemplo: `96670840-9` -> `96670840`. |
| `Documento.Rut_Proveedor` | `CMP_DOCUMT_DET_RUT.CMP_NUM_RUT` | Se envia el mismo RUT proveedor sin digito verificador. |
| `Documento.Rut_Proveedor` | `CMP_DOCUMT_DET_RUT.NUM_RUT` | Se envia el mismo RUT proveedor sin digito verificador. |
| `Documento.Numero_Documento` | `CMP_DOCUMT.NUM_DOCCMP` | Valor directo. |
| `Documento.Fecha_Emision` | `CMP_DOCUMT.FEC_EMIDCM` | Formato de salida `yyyy-MM-dd`. |
| `Nomina.Fecha_Nomina` | `CMP_DOCUMT.FEC_COMPRB` | Formato de salida `yyyy-MM-dd`. |
| `Documento.Fecha_Vencimiento` | `CMP_DOCUMT.FEC_VNCCTA` | Si no viene, usar `Fecha_Emision`. |
| `Documento.Fecha_Recepcion` | `CMP_DOCUMT.FECHA_REC_FE` | Formato de salida `yyyy-MM-dd`. |
| `Documento.Monto_Neto` | `CMP_DOCUMT.MTO_TOT_NTODIG` | Valor directo, `0` si viene nulo. |
| `Documento.Monto_Exento` | `CMP_DOCUMT.MTO_TOT_EXNDIG` | Valor directo, `0` si viene nulo. |
| `Documento.Monto_IVA` | `CMP_DOCUMT.MTO_TOT_IVADIG` | Valor directo, `0` si viene nulo. |
| `Documento.Monto_Total` | `CMP_DOCUMT.MTO_TOT_DOCDIG` | Valor directo, `0` si viene nulo. |
| `Documento.Numero_Documento` | `CMP_DOCUMT.NUM_FOL_DOCUMT` | Valor numerico del folio/documento. |
| `Documento.Tipo_ERP` | `CMP_DOCUMT.COD_TIP_DOCUMT` | Se normaliza via `ArtikosDocumentTypeMapper`. Ejemplo `33` -> `FEC`; si ya viene `FEC`, se envia `FEC`. |
| `Documento.Tipo_ERP`, `Documento.Numero_Documento`, `Documento.Proveedor` | `CMP_DOCUMT.GLS_DOCUMT`, `CMP_DOCUMT_DET.GLS_LINEA` | Ejemplo `33/2 DIMERC S.A.`. Usa el `Tipo_ERP` original y limita cabecera y línea a 40 y 30 caracteres, respectivamente. |
| `Conciliacion.Quantity` | `CMP_DOCUMT_DET.NUM_CANTDD` | Valor directo; si no viene, default `1`. |
| `Distribucion.Cod_CuentaContable` | `CMP_DOCUMT.COD_CUENTA` | Primera cuenta contable disponible en distribuciones. |
| `Distribucion.Cod_CuentaContable` | `CMP_DOCUMT_DET.COD_CUENTA` | Valor directo por linea; requerido por `ASI.CMP_DOCUMT_DET`. |
| `Distribucion.Cod_CentroCosto` | `CMP_DOCUMT_DET.COD_CCOSTO` | Valor directo. |
| `Distribucion.Monto_Neto` | `CMP_DOCUMT_DET.MTO_NETO` | Valor directo, `0` si viene nulo. |
| `Distribucion.Monto_Exento` | `CMP_DOCUMT_DET.MTO_EXENTO` | Valor directo, `0` si viene nulo. |
| `Distribucion.Monto_IVA` | `CMP_DOCUMT_DET.MTO_IVACLC` | Valor directo, `0` si viene nulo. |
| `Distribucion.Monto_Total` | `CMP_DOCUMT_DET.MTO_TOT_ITEM` | Valor directo, `0` si viene nulo. |

## Campos configurables por properties

| Property | Uso | Nota |
| --- | --- | --- |
| `procurement.mapping.document-type` | Raiz `COD_TIP_DOCUMT` | Default `CMP`. |
| `procurement.mapping.cod-sistem` | Filtro lookup ASI | Default `CM`. El valor enviado en `CMP_DOCUMT.COD_SISTEM` sale desde `GRL_MAE_ITEM_DET.COD_SISTEM`. |
| `procurement.mapping.val-tip-cambio` | `CMP_DOCUMT_DET.VAL_TIP_CAMBIO`, `HNR_DOCUMT_DET.VAL_TIP_CAMBIO` | Valor compartido de configuración. Por defecto `1`. |
| `procurement.mapping.pct-dscnto` | `CMP_DOCUMT_DET.PCT_DSCNTO`, `HNR_DOCUMT_DET.PCT_DSCNTO` | Valor compartido de configuración. Por defecto `0`. |
| `procurement.mapping.mto-dscnto` | `CMP_DOCUMT_DET.MTO_DSCNTO` | Default `0`. |
| `procurement.mapping.pct-iva` | `CMP_DOCUMT_DET.PCT_IVA` | Default `19`. |

Si falta una property obligatoria, el mapper lanza `ProcurementMappingException` con el nombre de la property.

## Campos resueltos desde ASI

Desde Sprint 9.5 se resuelven desde `GRL_MAE_ITEM_DET`:

- `COD_CONTBL`
- `COD_TIP_UNID`
- `GRL_COD_ITEM`
- `NUM_PERIODO`
- `COD_TIP_CNTA_ITEMS`
- `COD_SISTEM`
- `COD_MONEDA`

La validacion de cuenta contable, centro de costo y periodo abierto sigue quedando del lado de Procurement/ASI.

## Pendientes

- Validar catalogos ASI para evitar FK de cuenta o centro de costo al insertar en Procurement.
- Definir idempotencia para documentos enviados a Procurement.
- Definir estrategia de reintentos y errores al consumir `POST /api/v1/document`.
- Evaluar endpoint bulk en sprint posterior.

## HTTP client

El cliente HTTP Procurement vive en `ProcurementClient` y usa `RestClient`.

Properties:

```properties
procurement.client.enabled=false
procurement.client.base-url=
procurement.client.document-path=/api/v1/document
procurement.client.connect-timeout-ms=5000
procurement.client.read-timeout-ms=30000
```

Reglas iniciales:

- `enabled=false`: el cliente falla de forma controlada al intentar usarlo.
- HTTP `2xx` con `statusCode=0`: resultado exitoso.
- HTTP `2xx` con `statusCode!=0`: NOK funcional.
- HTTP `4xx` con body parseable: NOK funcional.
- HTTP `5xx`: error tecnico.
- Timeout/conexion: error tecnico.

El cliente no loguea el JSON completo en `INFO`. Request y response completos quedan reservados para `DEBUG`.

## Mapping HNR (Issues #42 y #33)

Para los tipos 885 y 886 se confirma funcionalmente el lookup `HO` + `RET`,
incluso si la boleta no tiene retencion monetaria. Configuracion independiente:

```properties
procurement.mapping.hnr.cod-sistem=HO
procurement.mapping.hnr.cod-impsto=RET
```

Overrides por entorno: `PROCUREMENT_MAPPING_HNR_COD_SISTEM`,
`PROCUREMENT_MAPPING_HNR_COD_IMPSTO`. Procurement exige `PCT_RETN`, pero
Artikos actualmente no entrega el porcentaje. Solo para las pruebas de
fábrica de #34 se admite `procurement.mapping.hnr.pct-retn`. El adaptador
transmite el valor configurado en cada línea de 885 y 886, sin derivarlo
de los montos ni recalcular retenciones. Si la propiedad está ausente,
`PCT_RETN` queda en `null` y no existe un valor por defecto.

La plantilla local muestra `12.25` como valor temporal de prueba. No es
una definición funcional aprobada. Se mantienen las restricciones de
ejecución del guard HNR. Retirar la propiedad y su uso temporal antes de
habilitar HNR en producción. La solución definitiva sigue pendiente en #32.

`ProcurementDistributionResolver` clasifica la familia con
`ArtikosDocumentFamilyResolver` y conserva un unico recorrido y un unico
`ProcurementMappingLookupService` sobre `GRL_MAE_ITEM_DET`. HNR toma sistema e
impuesto de su configuracion; CMP conserva su sistema existente y
`ProcurementTaxTypeResolver` (IVA/EXE). `ResolvedDistribution` no cambia.

En #34 se confirmó que el catálogo de `ArtikosDocumentTypeMapper` homologa
`885 → BHE` y `886 → BHE` a partir de `Documento.Tipo_Documento`. HNR toma
el tipo de esa fuente porque `Tipo_ERP` puede venir vacío. La raíz del JSON
sigue informando la familia `HNR`. CMP mantiene la homologación desde `Tipo_ERP`.

Las glosas HNR de cabecera y línea usan el mismo formateador que CMP,
`ProcurementDocumentGlossMapper`. Recibe el tipo homologado y compone
`TIPO_HOMOLOGADO/NUMERO_DOCUMENTO PROVEEDOR` también cuando `Observacion` o
`ItemDescription` vienen vacíos. Aplica el tratamiento existente de nulos,
el recorte de espacios finales y los límites de 40 caracteres en cabecera
y 30 por línea. Ejemplos de glosa HNR
`BHE/37503 PROVEEDOR EJEMPLO` para 885 y `BHE/4 PROVEEDOR EJEMPLO` para 886.

`ProcurementHnrDocumentMapper.toHnrDocumentRequest` construye un payload por
documento 885 o 886 para validar el contrato. Cada distribucion genera una
linea, aunque comparta cuenta y centro de costo con otra. El resolver conserva
el orden XML de las conciliaciones y distribuciones, y cada linea se asocia con
su origen y su consulta individual de ITEM_DET.

Artikos es la fuente de verdad para cantidades e importes. El mapper traspasa
los valores de origen con su precision, ceros, nulos y diferencias entre
cabecera y detalle, sin montos derivados, prorrateo, redondeo ni validacion de
cuadratura. El significado de `MTO_NETO_HNR` sigue pendiente en #32 por la
diferencia entre el neto de Artikos y el liquido historico de ASI.

| Campo raiz | Origen |
|---|---|
| `COD_TIP_DOCUMT` | Familia `HNR`, resuelta desde `Documento.Tipo_Documento`. |
| `CMP` | Nulo para esta familia. |
| `HNR.HNR_DOCUMT` | Una cabecera por documento. |
| `HNR.HNR_DOCUMT_DET` | Una linea por distribucion. |
| `HNR.HNR_DOCUMT_DET_RUT` | Un objeto de análisis RUT por documento, incluso si tiene varias conciliaciones o distribuciones. |

El análisis RUT HNR usa el mismo criterio confirmado para CMP. Toma la parte
numérica del RUT de proveedor ya resuelta para la cabecera y serializa ambos
RUT como números JSON.

| `HNR_DOCUMT_DET_RUT` | Origen |
|---|---|
| `HNR_NUM_RUT` | Mismo valor que `HNR_DOCUMT.NUM_RUT`. |
| `NUM_RUT` | RUT numérico del proveedor, igual al de cabecera. |
| `A_IND_VIGE` | `V` (vigente), mismo criterio que CMP. |

| `HNR_DOCUMT` | Origen |
|---|---|
| `COD_TIP_DOCUMT` | `BHE` para `Documento.Tipo_Documento` 885 o 886, mediante `ArtikosDocumentTypeMapper`. |
| `COD_EMPRES` | `Nomina.Cabecera.Msg_To` mediante `ArtikosCompanyMapper`. |
| `NUM_PERIODO` | Periodo de ITEM_DET si coincide entre todas las lineas. Nulo si difiere. |
| `NUM_RUT` | Parte numerica de `Documento.Rut_Proveedor` mediante `RutUtils`. |
| `NUM_DOCHON` | `Documento.Numero_Documento`, convertido al tipo numerico del contrato. |
| `COD_SISTEM` | Configuracion HNR, `HO` por defecto. |
| `COD_CONTBL` | Codigo contable de ITEM_DET si coincide entre todas las lineas. Nulo si difiere. |
| `CON_COD_EMPRES`, `CON_NUM_PERIODO` | Nulos. Están disponibles la empresa homologada de la nómina y el período de ITEM_DET cuando coincide entre líneas. Falta confirmar la clave del plan de cuentas de la cuenta de pago. |
| `COD_CUENTA` | Candidato de homologación de cabecera. Toma `Distribucion.Cod_Cta_Pago_Proveedor` como texto cuando todas las distribuciones informan exactamente la misma cuenta. Queda nulo si falta un valor o hay cuentas distintas. |
| `COD_TIP_CUENTA` | Nulo. Falta confirmar el tipo asociado a la cuenta de pago de cabecera. ITEM_DET devuelve el tipo de cuenta del ítem de cada distribución. |
| `FEC_EMIDCM` | `Documento.Fecha_Emision` mediante `ProcurementDateMapper`. |
| `GLS_DOCUMT` | Tipo homologado, `Documento.Numero_Documento` y `Documento.Proveedor`, con el formateador compartido y un máximo de 40 caracteres. |
| `MTO_TOTL_HNR` | `Documento.Monto_Total`. |
| `MTO_RETN_HNR` | `Documento.Monto_IVA`. |
| `MTO_NETO_HNR` | `Documento.Monto_Neto` (provisional). |
| `A_IND_VIGE` | `V` (vigente), con el mismo criterio de CMP. |
| `FEC_COMPRB` | Regla confirmada para 885 y 886. Toma `Nomina.Cabecera.Fecha_Nomina` y aplica `ProcurementDateMapper` con la misma regla que CMP. La fecha del XML se normaliza a `yyyy-MM-dd`. |
| `FEC_VNCCTA` | `Documento.Fecha_Vencimiento` mediante `ProcurementDateMapper`. |

| `HNR_DOCUMT_DET` | Origen |
|---|---|
| `NUM_LIN_DOCHON` | Posicion correlativa desde 1 en el orden original. |
| `GRL_COD_EMPRES` | Empresa homologada usada para consultar ITEM_DET. |
| `GRL_NUM_PERIODO`, `GRL_COD_ITEM` | Periodo y codigo de item de ITEM_DET. |
| `COD_SISTEM` | Sistema de la fila ITEM_DET consultada con la configuracion HNR. |
| `GRL2_COD_EMPRES`, `GRL2_NUM_PERIODO` | Nulos. Artikos entrega `Distribucion.Cod_CentroCosto` y están disponibles la empresa homologada y el período del ítem en ASI. Falta confirmar la clave del maestro de centros de costo. |
| `COD_CCOSTO` | `Distribucion.Cod_CentroCosto`, como texto. |
| `CON_COD_EMPRES`, `CON_NUM_PERIODO` | Nulos. Están disponibles la cuenta contable de la distribución, la empresa de consulta y el período de ITEM_DET. Falta confirmar la clave del plan de cuentas de esa línea. |
| `COD_CUENTA` | `Distribucion.Cod_CuentaContable`, como texto. Solo el lookup convierte el codigo a numero. |
| `COD_TIP_CUENTA`, `COD_CONTBL`, `COD_MONEDA`, `COD_TIP_UNID` | Tipo de cuenta de item, codigo contable, moneda y unidad de ITEM_DET. |
| `FEC_EMIDCM` | Fecha de emision del documento mediante `ProcurementDateMapper`. |
| `GLS_LINEA` | Tipo homologado de la cabecera, `Documento.Numero_Documento` y `Documento.Proveedor`, con el formateador compartido. |
| `NUM_CANTDD` | `Conciliacion.Quantity`. |
| `VAL_UNIT_MNDORG`, `MTO_MNDORG` | `Distribucion.Monto_Total` (provisional). |
| `VAL_TIP_CAMBIO` | `procurement.mapping.val-tip-cambio` en cada línea, por defecto `1`. El mapper transmite el valor sin convertir importes. |
| `PCT_DSCNTO` | `procurement.mapping.pct-dscnto` en cada línea, por defecto `0`. Se informa el valor sin calcular descuentos ni modificar los importes de Artikos. |
| `MTO_TOT_ITEM` | `Distribucion.Monto_Total`. |
| `PCT_RETN` | Obligatorio según Procurement. Solo para pruebas de fábrica, toma `procurement.mapping.hnr.pct-retn` si se configura. Ausente la propiedad, queda nulo. |
| `MTO_RETN_ITEM` | `Distribucion.Monto_IVA`. |
| `A_IND_VIGE` | `V` (vigente) en todas las líneas. |

CMP ya usa `Cod_Cta_Pago_Proveedor` para `CMP_DOCUMT.COD_CUENTA` y rechaza
cuentas distintas. En HNR, una discrepancia o un dato ausente deja
`HNR_DOCUMT.COD_CUENTA` nulo y conserva las líneas con sus cuentas originales.
La aceptación de la cuenta de pago como cuenta de cabecera y el tratamiento de
esos casos quedan por validar en Procurement. El contrato CMP no incluye las
claves compuestas `CON_*` ni `GRL2_*`, y el lookup actual consulta el ítem,
no los maestros de cuentas ni de centros de costo.

Los DTO HNR describen los campos que se serializan. El ejemplo de referencia
incluye los campos bajo revisión con valores, pero ninguno de esos dos
artefactos prueba que Procurement los exija. En #34 se debe verificar:

- Si Procurement exige `COD_CUENTA` y `COD_TIP_CUENTA` en cabecera y qué hacer cuando Artikos informa varias cuentas de pago o deja alguna vacía.
- Si exige las dos partes de `CON_*` en cabecera y detalle y las dos de `GRL2_*` en detalle, y de qué maestros provienen.
- Si acepta nulos en `NUM_PERIODO` o `COD_CONTBL` de cabecera si difieren entre líneas.

El mapper se prueba de forma aislada y a través de `ProcurementIntegrationService`
con ASI y HTTP simulados.

Ejemplos sinteticos generados por el mapper y verificados en pruebas:
[885](../src/test/resources/samples/procurement/hnr-885.json),
[886](../src/test/resources/samples/procurement/hnr-886.json) y
[dos conciliaciones con cuatro distribuciones](../src/test/resources/samples/procurement/hnr-multidistribucion.json).
