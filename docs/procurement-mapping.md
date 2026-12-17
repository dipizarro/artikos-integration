# Mapping Procurement CMP y HNR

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

Una vez clasificado CMP, el catálogo de `Tipo_ERP` acepta `33`, `34`,
`56`, `61` y los alias `NCC`, `FEC`, `FCE`, `FC`, `FCP`, `EFE`,
`END`, `OC`, `NDC` y `ECC`. HNR usa `Tipo_Documento` 885/886 para
homologar la cabecera a `BHE` y conserva reglas propias para NOMFACTRES.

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

## Estado actual de CMP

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

- Para un documento CMP se genera la rama `CMP` y se envía `HNR: null`.
- Para un documento HNR se aplica la [matriz HNR](#mapping-hnr-issues-42-y-33) bajo el guard de pruebas.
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

Para los tipos 885 y 886 el sistema HNR conserva `HO` como valor por defecto:

```properties
procurement.mapping.hnr.cod-sistem=HO
```

El override del sistema es `PROCUREMENT_MAPPING_HNR_COD_SISTEM`. La
definición aprobada en #32 usa `Documento.Monto_IVA` de la cabecera
(`DocumentoContable.montoIva`) para seleccionar el impuesto y porcentaje
comunes a todas las distribuciones del documento.

| `Documento.Monto_IVA` | Filtro `ITEM_DET.COD_IMPSTO` | `HNR_DOCUMT_DET.PCT_RETN` |
|---|---|---|
| Positivo | `RET` | `ASI.GRL_PARMTRS_INST.TSA_HNRR` como decimal |
| Cero | `EXE` | `0`, sin leer la tasa |
| Nulo o negativo | Sin homologación para el documento | Error controlado de mapping, sin POST. Pendiente de definición funcional. |

El primer documento RET que requiere la tasa la consulta por el datasource
APP. Se exige exactamente una fila con las dos vigencias `V` y tasa
informada. Se conserva el valor o el fallo de consulta durante esa nómina
y se resuelve de nuevo en la siguiente. Si falta la tasa, existen varias
filas, la tasa es nula o falla la consulta, cada RET afectado queda NOK
antes del POST. Los EXE no dependen de esa consulta. Preview y envío
individual resuelven la tasa por solicitud cuando corresponde.

Se retiraron `procurement.mapping.hnr.pct-retn` y
`procurement.mapping.hnr.cod-impsto`. El guard HNR sigue activo. Los
montos Artikos se conservan, incluidos los de retención por distribución.

`ProcurementDistributionResolver` clasifica la familia con
`ArtikosDocumentFamilyResolver` y conserva un unico recorrido y un unico
`ProcurementMappingLookupService` sobre `GRL_MAE_ITEM_DET`. HNR toma el
sistema de la configuración y el impuesto de la regla documental. CMP conserva su sistema existente y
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

La matriz se contrastó con el parser XML, el dominio, el mapper, los DTO,
las propiedades y los snapshots HNR. **Confirmado** corresponde a una
regla funcional ratificada para esta etapa; **Implementado**, a una regla
verificada en código y pruebas; **Provisional**, a un valor en uso que
requiere definición; **Pendiente**, a una semántica o destino por resolver.
La persistencia reportada en QA valida los casos ejecutados.

| Raíz / rama HNR | Fuente y comportamiento | Default | Estado |
|---|---|---|---|
| `COD_TIP_DOCUMT` | `Documento.Tipo_Documento` → `DocumentoContable.tipoDocumento` → familia `HNR`. | — | Confirmado |
| `CMP` | Rama ajena a la familia seleccionada. | `null` | Implementado |
| `HNR` | DTO de la familia con los tres componentes siguientes. | — | Implementado |
| `HNR.HNR_DOCUMT` | Una cabecera por documento. | — | Implementado |
| `HNR.HNR_DOCUMT_DET` | Una línea por distribución, con el orden del XML. | — | Confirmado |
| `HNR.HNR_DOCUMT_DET_RUT` | Un objeto por documento, independiente del número de líneas. | — | Confirmado |

| `HNR_DOCUMT` | Fuente XML / dominio y transformación | Default o condición | Estado |
|---|---|---|---|
| `COD_TIP_DOCUMT` | `Tipo_Documento` → `tipoDocumento` → `BHE` para 885 y 886. | — | Confirmado |
| `COD_EMPRES` | `Cabecera.Msg_To` → `cabecera.msgTo` → empresa homologada. | — | Implementado |
| `NUM_PERIODO` | `ITEM_DET.numPeriodo`, común a todas las líneas. | `null` si difiere. | Implementado; aceptación del nulo pendiente |
| `NUM_RUT` | `Rut_Proveedor` → `rutProveedor` → parte numérica mediante `RutUtils`. | — | Implementado |
| `NUM_DOCHON` | `Numero_Documento` → `numeroDocumento` → entero. Falta o formato inválido produce error de mapping. | — | Implementado |
| `COD_SISTEM` | `procurement.mapping.hnr.cod-sistem`. | `HO` | Confirmado |
| `COD_CONTBL` | `ITEM_DET.codContbl`, común a todas las líneas. | `null` si difiere. | Implementado; aceptación del nulo pendiente |
| `CON_COD_EMPRES` | Empresa del plan de la cuenta de pago por homologar. | `null` | Pendiente |
| `CON_NUM_PERIODO` | Período del plan de la cuenta de pago por homologar. | `null` | Pendiente |
| `COD_CUENTA` | `Cod_Cta_Pago_Proveedor` → `DistribucionContable.codCtaPagoProveedor`, como texto si coincide en todas las líneas. | `null` si falta o difiere. | Provisional; confirmar equivalencia y ausencias |
| `COD_TIP_CUENTA` | Tipo de la cuenta de pago por homologar. | `null` | Pendiente |
| `FEC_EMIDCM` | `Fecha_Emision` → `fechaEmision` → `ProcurementDateMapper`. | Sin fecha de reemplazo. | Implementado |
| `GLS_DOCUMT` | Tipo homologado, `numeroDocumento` y `proveedor`. Formateador compartido, máximo 40. | — | Confirmado |
| `MTO_TOTL_HNR` | `Monto_Total` → `montoTotal`, directo y sin cálculo. | Conserva nulos y ceros. | Implementado; semántica #32 |
| `MTO_RETN_HNR` | `Monto_IVA` → `montoIva`, directo y sin cálculo. | Conserva nulos y ceros. | Implementado; semántica #32 |
| `MTO_NETO_HNR` | `Monto_Neto` → `montoNeto`, directo. | Conserva nulos y ceros. | Provisional; resolver neto/líquido en #32 |
| `A_IND_VIGE` | Constante de vigencia. | `V` | Confirmado |
| `FEC_COMPRB` | `Cabecera.Fecha_Nomina` → `fechaNomina` → fecha normalizada por `ProcurementDateMapper`, como CMP. | Sin fecha de reemplazo. | Confirmado |
| `FEC_VNCCTA` | `Fecha_Vencimiento` → `fechaVencimiento` → `ProcurementDateMapper`. | Sin fecha de reemplazo. | Implementado |

| `HNR_DOCUMT_DET` | Fuente XML / dominio y transformación | Default o condición | Estado |
|---|---|---|---|
| `NUM_LIN_DOCHON` | Posición de cada distribución en el recorrido del XML. | Correlativo desde 1. | Implementado |
| `GRL_COD_EMPRES` | Empresa homologada usada para consultar ITEM_DET. | — | Implementado |
| `GRL_NUM_PERIODO` | `ITEM_DET.numPeriodo`. | — | Implementado |
| `GRL_COD_ITEM` | `ITEM_DET.grlCodItem`. | — | Implementado |
| `COD_SISTEM` | Sistema de la fila ITEM_DET, consultada con el filtro HNR. | Filtro `HO` si no se sobreescribe. | Confirmado |
| `ITEM_DET.COD_IMPSTO` (filtro de lookup) | `RET` o `EXE` por `Documento.Monto_IVA`. La fila homologada aporta `GRL_COD_ITEM` y sus demás campos al JSON. | La rama HNR del JSON carece de una propiedad `COD_IMPSTO`. | Confirmado; disponibilidad EXE por cuenta en QA pendiente |
| `GRL2_COD_EMPRES` | Empresa del maestro de centro de costo por homologar. | `null` | Pendiente |
| `GRL2_NUM_PERIODO` | Período del maestro de centro de costo por homologar. | `null` | Pendiente |
| `COD_CCOSTO` | `Cod_CentroCosto` → `DistribucionContable.codCentroCosto` como texto. | `null` si falta o está en blanco. | Implementado |
| `CON_COD_EMPRES` | Empresa del plan de la cuenta contable de línea por homologar. | `null` | Pendiente |
| `CON_NUM_PERIODO` | Período del plan de la cuenta contable de línea por homologar. | `null` | Pendiente |
| `COD_CUENTA` | `Cod_CuentaContable` → `DistribucionContable.codCuentaContable` como texto. La conversión numérica se usa en el lookup. | — | Implementado |
| `COD_TIP_CUENTA` | Tipo de cuenta del ítem desde `ITEM_DET.codTipCuenta`. | — | Implementado |
| `COD_CONTBL` | `ITEM_DET.codContbl` de la línea. | — | Implementado |
| `COD_MONEDA` | `ITEM_DET.codMoneda`. | — | Implementado |
| `COD_TIP_UNID` | `ITEM_DET.codTipUnid`. | — | Implementado |
| `FEC_EMIDCM` | `Fecha_Emision` → `documento.fechaEmision` normalizada. | Sin fecha de reemplazo. | Implementado |
| `GLS_LINEA` | Tipo homologado, `numeroDocumento` y `proveedor`. Formateador compartido, máximo 30. | — | Confirmado |
| `NUM_CANTDD` | `Conciliacion.Quantity` → `quantity` de la conciliación de origen. | Conserva nulos y ceros. | Implementado; reglas de detalle #32 |
| `VAL_UNIT_MNDORG` | `Distribucion.Monto_Total` → `distribucion.montoTotal`, directo. | Conserva nulos y ceros. | Provisional; confirmar semántica #32 |
| `MTO_MNDORG` | `Distribucion.Monto_Total` → `distribucion.montoTotal`, directo. | Conserva nulos y ceros. | Provisional; confirmar semántica #32 |
| `VAL_TIP_CAMBIO` | `procurement.mapping.val-tip-cambio`; se transmite sin convertir montos. | `1` | Confirmado |
| `PCT_DSCNTO` | `procurement.mapping.pct-dscnto`; se transmite sin calcular descuentos. | `0` | Confirmado |
| `MTO_TOT_ITEM` | `Distribucion.Monto_Total` → `distribucion.montoTotal`, directo. | Conserva nulos y ceros. | Implementado; semántica #32 |
| `PCT_RETN` | Tasa institucional decimal `TSA_HNRR` para RET y `0` para EXE. Se transmite en cada línea. | La falta o ambigüedad de tasa impide el POST RET. | Confirmado para retención positiva o cero |
| `MTO_RETN_ITEM` | `Distribucion.Monto_IVA` → `distribucion.montoIva`, directo. | Conserva nulos y ceros. | Implementado; semántica #32 |
| `A_IND_VIGE` | Constante de vigencia. | `V` | Confirmado |

| `HNR_DOCUMT_DET_RUT` | Fuente XML / dominio y transformación | Default | Estado |
|---|---|---|---|
| `HNR_NUM_RUT` | Mismo RUT numérico de `HNR_DOCUMT.NUM_RUT`. | — | Confirmado |
| `NUM_RUT` | Mismo RUT numérico de `HNR_DOCUMT.NUM_RUT`. | — | Confirmado |
| `A_IND_VIGE` | Constante de vigencia. | `V` | Confirmado |

CMP ya usa `Cod_Cta_Pago_Proveedor` para `CMP_DOCUMT.COD_CUENTA` y rechaza
cuentas distintas. En HNR, una discrepancia o un dato ausente deja
`HNR_DOCUMT.COD_CUENTA` nulo y conserva las líneas con sus cuentas originales.
La aceptación de la cuenta de pago como cuenta de cabecera y el tratamiento de
esos casos quedan por validar en Procurement. El contrato CMP no incluye las
claves compuestas `CON_*` ni `GRL2_*`, y el lookup actual consulta el ítem,
no los maestros de cuentas ni de centros de costo.

Los ejemplos y DTO muestran la forma del contrato. Las variantes no
certificadas por los casos reportados de #34 incluyen:

- Si Procurement exige `COD_CUENTA` y `COD_TIP_CUENTA` en cabecera y qué hacer cuando Artikos informa varias cuentas de pago o deja alguna vacía.
- Si exige las dos partes de `CON_*` en cabecera y detalle y las dos de `GRL2_*` en detalle, y de qué maestros provienen.
- Si acepta nulos en `NUM_PERIODO` o `COD_CONTBL` de cabecera si difieren entre líneas.

El mapper se prueba de forma aislada y a través de `ProcurementIntegrationService`
con ASI y HTTP simulados.

Ejemplos sinteticos generados por el mapper y verificados en pruebas:
[885](../src/test/resources/samples/procurement/hnr-885.json),
[886](../src/test/resources/samples/procurement/hnr-886.json) y
[dos conciliaciones con cuatro distribuciones](../src/test/resources/samples/procurement/hnr-multidistribucion.json).


### Definiciones pendientes para liberar HNR

| Frente | Decisión o evidencia pendiente |
|---|---|
| [#32 — Mapping funcional HNR](https://github.com/dipizarro/artikos-integration/issues/32) | Confirmar semántica y origen de bruto, líquido y retención de cabecera y línea, reglas de cantidad/distribución, diferencias 885/886 y suficiencia del parser/dominio. Validar `VAL_UNIT_MNDORG`, `MTO_MNDORG` y `MTO_NETO_HNR` sin derivar importes. |
| [#32 — Casos de retención sin definición](https://github.com/dipizarro/artikos-integration/issues/32) | Definir el tratamiento de `Documento.Monto_IVA` nulo o negativo. El Adapter los marca NOK de mapping sin POST mientras se confirma la regla. |
| #32 — Homologaciones HNR EXE | Confirmar en ASI QA el permiso de lectura de parámetros institucionales y las homologaciones vigentes `HO/EXE` por empresa y cuenta (o sistema HNR configurado). |
| #34 — Contrato y maestros ASI | Confirmar cuenta y tipo de cabecera, claves `CON_*` y `GRL2_*`, y aceptación de nulos de cabecera ante diferencias entre líneas. La prueba parcial QA no cubre todos estos casos. |
| #34 — Artikos remoto | Confirmar `Tipo_ERP` de origen y si `DocTipoDoc` debe informar 885/886 o BHE; aprobar el significado bruto/líquido de `Monto` y validar aceptación de NOMFACTRES remoto con el flujo autorizado. |
| #35 / #27 — Aprobación y liberación | Completar las definiciones y la validación QA/remota, registrar regresión CMP, acordar con Procurement el riesgo de folios concurrentes y obtener aprobación funcional y operativa. |
