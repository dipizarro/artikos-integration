# Consultas SQL operativas

Las consultas de esta guía son de solo lectura.

## Tasa institucional y homologaciones HNR en ASI QA

Ejecutar con el usuario APP autorizado en QA. Si una nómina contiene
documentos RET, esta consulta debe devolver exactamente una fila con
`TSA_HNRR` informado. La tasa se lee como decimal.

```sql
SELECT TSA_HNRR
FROM ASI.GRL_PARMTRS_INST
WHERE VIG_PRMTRS_INST = 'V'
  AND A_IND_VIGE = 'V';
```

Para cada combinación de empresa y cuenta de distribución, usar
`:impuesto = 'EXE'` cuando el monto de retención de cabecera es cero,
o `'RET'` cuando es positivo. Usar el sistema HNR configurado
(`HO` por defecto). Debe quedar una única fila de detalle y
`MAESTRO_VIGENTE = 'SI'`.

```sql
SELECT d.NUM_PERIODO, d.GRL_COD_ITEM, d.COD_MONEDA, d.COD_IMPSTO,
       CASE WHEN EXISTS (
           SELECT 1
           FROM ASI.GRL_MAE_ITEM m
           WHERE TRIM(m.COD_EMPRES) = TRIM(d.COD_EMPRES)
             AND m.NUM_PERIODO = d.NUM_PERIODO
             AND TRIM(m.GRL_COD_ITEM) = TRIM(d.GRL_COD_ITEM)
             AND TRIM(m.A_IND_VIGE) = 'V'
       ) THEN 'SI' ELSE 'NO' END AS MAESTRO_VIGENTE
FROM ASI.GRL_MAE_ITEM_DET d
WHERE TRIM(d.COD_EMPRES) = :empresa
  AND d.COD_CUENTA = :cuenta
  AND TRIM(d.COD_SISTEM) = :sistema
  AND TRIM(d.COD_IMPSTO) = :impuesto
  AND TRIM(d.A_IND_VIGE) = 'V'
  AND d.NUM_PERIODO = (
      SELECT MAX(g.NUM_PERIODO)
      FROM ASI.GRL_MAE_ITEM_DET g
      WHERE TRIM(g.COD_EMPRES) = :empresa
        AND g.COD_CUENTA = :cuenta
        AND TRIM(g.COD_SISTEM) = :sistema
        AND TRIM(g.COD_IMPSTO) = :impuesto
        AND TRIM(g.A_IND_VIGE) = 'V'
  );
```

## Persistencia HNR en ASI QA

Consultar con permisos de lectura en el esquema de QA usado por Procurement.
Confirmar nombres físicos y claves antes de usar las consultas de negocio.
Los nombres siguientes se basan en el modelo y la consulta de duplicados
del [commit de Procurement](https://github.com/dipizarro/procurement-main/commit/0e3ba79fd8795dfdf7ec6a12704a6c24c68d1809).
Los nombres JSON, en particular los del análisis RUT, pueden diferir de los físicos.

```sql
SELECT table_name, column_name, data_type, data_precision, data_scale, nullable
FROM all_tab_columns
WHERE owner = UPPER(:owner_qa)
  AND table_name IN ('HNR_DOCUMT', 'HNR_DOCUMT_DET', 'HNR_DOCUMT_DET_RUT')
ORDER BY table_name, column_id;

SELECT c.table_name, c.constraint_type, c.constraint_name,
       k.position, k.column_name, c.r_owner, c.r_constraint_name
FROM all_constraints c
JOIN all_cons_columns k
  ON k.owner = c.owner AND k.constraint_name = c.constraint_name
WHERE c.owner = UPPER(:owner_qa)
  AND c.table_name IN ('HNR_DOCUMT', 'HNR_DOCUMT_DET', 'HNR_DOCUMT_DET_RUT')
  AND c.constraint_type IN ('P', 'U', 'R')
ORDER BY c.table_name, c.constraint_name, k.position;
```

Tomar empresa, período, RUT numérico y `NUM_DOCHON` del JSON correlacionado.
Usar el tipo de cabecera `BHE`. El folio interno `NUM_FOL_DOCUMT` lo genera
Procurement. Si el diccionario confirma los nombres, consultar:

```sql
SELECT cod_tip_documt, cod_empres, num_periodo, num_rut, num_dochon,
       num_fol_documt, fec_comprb, cod_cuenta, mto_totl_hnr, mto_retn_hnr, mto_neto_hnr
FROM ASI.HNR_DOCUMT
WHERE TRIM(cod_tip_documt) = :tipo AND cod_empres = :empresa
  AND num_periodo = :periodo AND num_rut = :rut AND num_dochon = :num_dochon;

SELECT num_lin_dochon, cod_cuenta, cod_ccosto, mto_tot_item, pct_retn, mto_retn_item
FROM ASI.HNR_DOCUMT_DET
WHERE TRIM(cod_tip_documt) = :tipo AND cod_empres = :empresa
  AND num_periodo = :periodo AND num_rut = :rut AND num_dochon = :num_dochon
ORDER BY num_lin_dochon;

SELECT hnr_num_rut, num_rut, num_lin_dochon, a_ind_vige
FROM ASI.HNR_DOCUMT_DET_RUT
WHERE TRIM(cod_tip_documt) = :tipo AND cod_empres = :empresa
  AND num_periodo = :periodo AND hnr_num_rut = :rut AND num_dochon = :num_dochon
ORDER BY num_lin_dochon, num_rut;
```

Comparar cabecera, línea única, tasa decimal y análisis RUT con el payload.
Verificar que `MTO_RETN_HNR` y `MTO_RETN_ITEM` coincidan con
`Documento.Monto_IVA` del XML de origen. El JSON lleva un objeto de análisis
por documento y Procurement lo persiste asociado a su línea. Para un
duplicado reconocido, contrastar la
misma clave antes y después de la repetición autorizada y comprobar que se
conserva el conjunto original. El código `-20` clasifica el resultado
funcional, mientras que las consultas comprueban la persistencia.

Estas consultas son de apoyo para soporte y operacion. Ajustar nombres de schema si el usuario Oracle no apunta directamente al schema de la aplicacion.

## CONTROL_NOMINA

### Resumen por job y status

```sql
SELECT STATUS, COUNT(*) AS TOTAL
FROM CONTROL_NOMINA
WHERE JOB_EXECUTION_ID = :jobExecutionId
GROUP BY STATUS
ORDER BY STATUS;
```

### Detalle por job

```sql
SELECT JOB_EXECUTION_ID,
       NUMERO_NOMINA,
       STATUS,
       TOTAL_DOCUMENTS,
       TOTAL_OK,
       TOTAL_NOK,
       TOTAL_CONCILIACIONES,
       TOTAL_DISTRIBUCIONES,
       CREATED_AT,
       UPDATED_AT,
       ERROR_MESSAGE
FROM CONTROL_NOMINA
WHERE JOB_EXECUTION_ID = :jobExecutionId
ORDER BY NUMERO_NOMINA;
```

### Buscar nomina especifica

```sql
SELECT *
FROM CONTROL_NOMINA
WHERE NUMERO_NOMINA = :numeroNomina
ORDER BY CREATED_AT DESC;
```

### Nominas OK que serian omitidas en reproceso

```sql
SELECT NUMERO_NOMINA,
       JOB_EXECUTION_ID,
       TOTAL_DOCUMENTS,
       TOTAL_OK,
       TOTAL_NOK,
       CREATED_AT,
       UPDATED_AT
FROM CONTROL_NOMINA
WHERE STATUS = 'OK'
ORDER BY NVL(UPDATED_AT, CREATED_AT) DESC;
```

### Nominas ERROR candidatas a reproceso

```sql
SELECT NUMERO_NOMINA,
       JOB_EXECUTION_ID,
       ERROR_MESSAGE,
       CREATED_AT,
       UPDATED_AT
FROM CONTROL_NOMINA
WHERE STATUS = 'ERROR'
ORDER BY NVL(UPDATED_AT, CREATED_AT) DESC;
```

### Ultimas ejecuciones por numeroNomina

```sql
SELECT NUMERO_NOMINA,
       JOB_EXECUTION_ID,
       STATUS,
       TOTAL_DOCUMENTS,
       TOTAL_OK,
       TOTAL_NOK,
       CREATED_AT,
       UPDATED_AT,
       ERROR_MESSAGE
FROM CONTROL_NOMINA
WHERE NUMERO_NOMINA = :numeroNomina
ORDER BY NVL(UPDATED_AT, CREATED_AT) DESC;
```

### Buscar nomina en un job especifico

```sql
SELECT *
FROM CONTROL_NOMINA
WHERE JOB_EXECUTION_ID = :jobExecutionId
  AND NUMERO_NOMINA = :numeroNomina;
```

### Ultimas ejecuciones con error

```sql
SELECT JOB_EXECUTION_ID,
       NUMERO_NOMINA,
       STATUS,
       ERROR_MESSAGE,
       CREATED_AT,
       UPDATED_AT
FROM CONTROL_NOMINA
WHERE STATUS = 'ERROR'
ORDER BY NVL(UPDATED_AT, CREATED_AT) DESC;
```

### Totales por dia

```sql
SELECT TRUNC(CREATED_AT) AS FECHA,
       STATUS,
       COUNT(*) AS TOTAL_NOMINAS,
       SUM(NVL(TOTAL_DOCUMENTS, 0)) AS TOTAL_DOCUMENTOS,
       SUM(NVL(TOTAL_OK, 0)) AS TOTAL_OK,
       SUM(NVL(TOTAL_NOK, 0)) AS TOTAL_NOK
FROM CONTROL_NOMINA
GROUP BY TRUNC(CREATED_AT), STATUS
ORDER BY FECHA DESC, STATUS;
```

### Errores mas frecuentes

```sql
SELECT ERROR_MESSAGE,
       COUNT(*) AS TOTAL
FROM CONTROL_NOMINA
WHERE STATUS = 'ERROR'
  AND ERROR_MESSAGE IS NOT NULL
GROUP BY ERROR_MESSAGE
ORDER BY TOTAL DESC;
```

### Nominas en PROCESSING antiguas

```sql
SELECT JOB_EXECUTION_ID,
       NUMERO_NOMINA,
       STATUS,
       CREATED_AT,
       UPDATED_AT
FROM CONTROL_NOMINA
WHERE STATUS = 'PROCESSING'
  AND CREATED_AT < SYSTIMESTAMP - INTERVAL '1' HOUR
ORDER BY CREATED_AT;
```

## Spring Batch metadata

### Ultimas ejecuciones

```sql
SELECT JOB_EXECUTION_ID,
       STATUS,
       START_TIME,
       END_TIME,
       EXIT_CODE,
       EXIT_MESSAGE
FROM BATCH_JOB_EXECUTION
ORDER BY JOB_EXECUTION_ID DESC;
```

### Estado de jobs con nombre

```sql
SELECT BJI.JOB_NAME,
       BJE.JOB_EXECUTION_ID,
       BJE.STATUS,
       BJE.START_TIME,
       BJE.END_TIME,
       BJE.EXIT_CODE,
       BJE.EXIT_MESSAGE
FROM BATCH_JOB_EXECUTION BJE
JOIN BATCH_JOB_INSTANCE BJI
  ON BJI.JOB_INSTANCE_ID = BJE.JOB_INSTANCE_ID
ORDER BY BJE.JOB_EXECUTION_ID DESC;
```

### Parametros de un job

```sql
SELECT *
FROM BATCH_JOB_EXECUTION_PARAMS
WHERE JOB_EXECUTION_ID = :jobExecutionId
ORDER BY PARAMETER_NAME;
```

### Steps por jobExecutionId

```sql
SELECT STEP_EXECUTION_ID,
       STEP_NAME,
       STATUS,
       READ_COUNT,
       WRITE_COUNT,
       COMMIT_COUNT,
       ROLLBACK_COUNT,
       START_TIME,
       END_TIME,
       EXIT_CODE,
       EXIT_MESSAGE
FROM BATCH_STEP_EXECUTION
WHERE JOB_EXECUTION_ID = :jobExecutionId
ORDER BY STEP_EXECUTION_ID;
```

### Exit message de job fallido

```sql
SELECT JOB_EXECUTION_ID,
       STATUS,
       EXIT_CODE,
       EXIT_MESSAGE,
       START_TIME,
       END_TIME
FROM BATCH_JOB_EXECUTION
WHERE STATUS = 'FAILED'
ORDER BY JOB_EXECUTION_ID DESC;
```

### Jobs activos

```sql
SELECT BJI.JOB_NAME,
       BJE.JOB_EXECUTION_ID,
       BJE.STATUS,
       BJE.START_TIME,
       BJE.LAST_UPDATED
FROM BATCH_JOB_EXECUTION BJE
JOIN BATCH_JOB_INSTANCE BJI
  ON BJI.JOB_INSTANCE_ID = BJE.JOB_INSTANCE_ID
WHERE BJE.STATUS IN ('STARTING', 'STARTED', 'STOPPING')
ORDER BY BJE.START_TIME DESC;
```

### Jobs activos por perfil

```sql
SELECT BJE.JOB_EXECUTION_ID,
       BJI.JOB_NAME,
       BJE.STATUS,
       BJE.START_TIME,
       P.PARAMETER_VALUE AS PROFILE
FROM BATCH_JOB_EXECUTION BJE
JOIN BATCH_JOB_INSTANCE BJI
  ON BJI.JOB_INSTANCE_ID = BJE.JOB_INSTANCE_ID
LEFT JOIN BATCH_JOB_EXECUTION_PARAMS P
  ON P.JOB_EXECUTION_ID = BJE.JOB_EXECUTION_ID
 AND P.PARAMETER_NAME = 'profile'
WHERE BJE.STATUS IN ('STARTING', 'STARTED', 'STOPPING')
ORDER BY BJE.START_TIME DESC;
```

### Duracion de ejecuciones recientes

```sql
SELECT BJE.JOB_EXECUTION_ID,
       BJI.JOB_NAME,
       BJE.STATUS,
       BJE.START_TIME,
       BJE.END_TIME,
       ROUND((CAST(BJE.END_TIME AS DATE) - CAST(BJE.START_TIME AS DATE)) * 24 * 60, 2) AS DURATION_MINUTES
FROM BATCH_JOB_EXECUTION BJE
JOIN BATCH_JOB_INSTANCE BJI
  ON BJI.JOB_INSTANCE_ID = BJE.JOB_INSTANCE_ID
WHERE BJE.START_TIME IS NOT NULL
ORDER BY BJE.JOB_EXECUTION_ID DESC;
```

### Candidatos antiguos para purga manual de revision

No ejecutar deletes manuales salvo procedimiento aprobado. Esta consulta solo ayuda a estimar volumen.

```sql
SELECT STATUS,
       COUNT(*) AS TOTAL
FROM BATCH_JOB_EXECUTION
WHERE END_TIME IS NOT NULL
  AND NVL(END_TIME, CREATE_TIME) < SYSTIMESTAMP - INTERVAL '30' DAY
  AND STATUS IN ('COMPLETED', 'ABANDONED')
GROUP BY STATUS;
```

## Validacion ejecucion remota Artikos

### Ultimos registros CONTROL_NOMINA

```sql
SELECT *
FROM CONTROL_NOMINA
ORDER BY CREATED_AT DESC;
```

### Control por numero de nomina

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
WHERE NUMERO_NOMINA = :numeroNomina
ORDER BY CREATED_AT DESC;
```

### Ultimas ejecuciones Spring Batch

```sql
SELECT JOB_EXECUTION_ID,
       STATUS,
       START_TIME,
       END_TIME,
       EXIT_CODE,
       EXIT_MESSAGE
FROM BATCH_JOB_EXECUTION
ORDER BY JOB_EXECUTION_ID DESC;
```
