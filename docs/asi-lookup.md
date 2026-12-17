# ASI lookup for Procurement mapping

## Objetivo

El lookup ASI completa campos requeridos por Procurement que no deben mantenerse como properties ni ser inferidos manualmente desde el adapter.

## Tablas usadas

- `ASI.GRL_MAE_ITEM`
- `ASI.GRL_MAE_ITEM_DET`

La aplicacion consulta estas tablas usando Spring Data JPA con entidades de solo lectura logica. No se usa SQL nativo para el lookup.

## Implementacion

Clases principales:

- `GrlMaeItemEntity`
- `GrlMaeItemDetEntity`
- `GrlMaeItemRepository`
- `GrlMaeItemDetRepository`
- `ProcurementMappingLookupService`

El lookup usa el datasource APP, que comparte con `CONTROL_NOMINA`.
La metadata `BATCH_*` usa el datasource BATCH. CMP y HNR comparten el
lookup por empresa y distribución.

## Campos de busqueda actuales

| Campo | Fuente | Uso |
| --- | --- | --- |
| `COD_EMPRES` | `Nomina.cabecera.msgTo`, resuelto por `ArtikosCompanyMapper` | Filtra la empresa ASI antes de homologar la cuenta. |
| `COD_CUENTA` | `DistribucionContable.codCuentaContable` | Cuenta contable de la linea Artikos. |
| `COD_SISTEM` | Configuración de la familia | CMP `procurement.mapping.cod-sistem`, default `CM`. HNR `procurement.mapping.hnr.cod-sistem`, default `HO`. |
| `COD_IMPSTO` | Regla de la familia | CMP conserva preferencias por `Tipo_Monto` y su fallback sobre `Monto_Neto`. HNR usa `RET` si `Documento.Monto_IVA > 0` y `EXE` si es cero. |
| `A_IND_VIGE` | Constante | Solo registros vigentes `V`. |
| `NUM_PERIODO` | `MAX(NUM_PERIODO)` en ASI | Se usa el periodo mas alto disponible para la misma empresa/cuenta/sistema/impuesto/vigencia. |

Query JPQL usada por `GrlMaeItemDetRepository`:

```sql
SELECT detail
FROM GrlMaeItemDetEntity detail
WHERE TRIM(detail.id.codEmpres) = :codEmpres
  AND detail.id.codCuenta = :codCuenta
  AND TRIM(detail.id.codSistem) = :codSistem
  AND TRIM(detail.id.codImpsto) = :codImpsto
  AND TRIM(detail.aIndVige) = :aIndVige
  AND detail.id.numPeriodo = (
      SELECT MAX(latest.id.numPeriodo)
      FROM GrlMaeItemDetEntity latest
      WHERE TRIM(latest.id.codEmpres) = :codEmpres
        AND latest.id.codCuenta = :codCuenta
        AND TRIM(latest.id.codSistem) = :codSistem
        AND TRIM(latest.id.codImpsto) = :codImpsto
        AND TRIM(latest.aIndVige) = :aIndVige
  )
```

El detalle encontrado entrega `NUM_PERIODO`, `COD_MONEDA`, `COD_CONTBL`, `COD_TIP_CNTA_ITEMS` y `GRL_COD_ITEM`, que luego se usan para poblar Procurement y validar que exista maestro vigente en `GRL_MAE_ITEM`.

`NUM_PERIODO` no viene como dato confiable previo al lookup, por eso se calcula en ASI con el periodo mas alto vigente que cumple los filtros. `COD_MONEDA` no se usa como filtro de entrada porque actualmente se obtiene desde `GRL_MAE_ITEM_DET`. Si persiste ambiguedad dentro del periodo mas alto para la misma empresa/cuenta/sistema/impuesto/vigencia, se requiere que Artikos o una regla de negocio entregue una moneda u otro discriminador canonico para resolver de forma unica.

## Campos obtenidos

| Campo ASI | Uso Procurement |
| --- | --- |
| `GRL_COD_ITEM` | `CMP_DOCUMT_DET.GRL_COD_ITEM` |
| `COD_TIP_UNID` | `CMP_DOCUMT_DET.COD_TIP_UNID` |
| `COD_TIP_CNTA_ITEMS` | `CMP_DOCUMT.COD_TIP_CUENTA` y `CMP_DOCUMT_DET.COD_TIP_CUENTA` |
| `COD_CONTBL` | `CMP_DOCUMT.COD_CONTBL` |
| `COD_SISTEM` | `CMP_DOCUMT.COD_SISTEM` |
| `NUM_PERIODO` | `CMP_DOCUMT.NUM_PERIODO` |
| `COD_MONEDA` | `CMP_DOCUMT.COD_MONEDA` |
| `COD_IMPSTO` | Trazabilidad del mapping aplicado |
| `COD_CUENTA` | Validacion de la cuenta homologada |

## Regla COD_IMPSTO

En CMP, los valores `AFECTO/AFECTA` o `EXENTO/EXENTA` de `Tipo_Monto`
tienen prioridad. Para los demás valores se usa:

- `Monto_Neto > 0` -> `IVA`
- `Monto_Neto <= 0` o nulo -> `EXE`

En HNR, el importe de retención de cabecera determina el impuesto para la
única distribución admitida por documento.
Cada cuenta EXE requiere una fila vigente del detalle con el sistema HNR
y un maestro vigente en el último período aplicable. Un detalle RET
existente no satisface la búsqueda EXE. Consultar
[verificación de tasa y homologaciones HNR](sql-queries.md#tasa-institucional-y-homologaciones-hnr-en-asi-qa).

## Validaciones

- Si no hay detalle vigente en `GRL_MAE_ITEM_DET`, el mapper falla con `ProcurementMappingException`.
- Si hay mas de un detalle vigente en el periodo mas alto para la misma empresa/cuenta/sistema/impuesto, el mapper falla por ambiguedad e informa filtros, cantidad y hasta 10 mappings candidatos.
- Si existe detalle, pero no existe maestro vigente en `GRL_MAE_ITEM`, el mapper falla.
- Con códigos contables distintos, CMP rechaza el mapping de cabecera. HNR
  informa cabecera nula para ese campo y conserva los códigos por línea.
  Ver [matriz HNR](procurement-mapping.md#mapping-hnr-issues-42-y-33).

## Fuera de alcance actual

- Validar centro de costo contra catalogo ASI.
- Validar cuenta contra `CON_PLN_CUENTA` antes de llamar Procurement.
- Validar periodo abierto.
- Resolver ambiguedades automaticamente cuando existan multiples mappings vigentes.
