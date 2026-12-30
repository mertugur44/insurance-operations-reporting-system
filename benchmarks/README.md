# Oracle benchmark

Oracle Free 23.26 in Docker, Java 17, JDBC 23.26.4.0.0, UTC. A separate schema held 100,000 policies, 1,000,000 payments and 25,000 claims. The demo dataset was untouched. Each workload ran three warm-ups and 20 measured iterations on the same data. The table gives medians, including JDBC result consumption. Logical reads are session deltas from `v$mystat` and include the measurement query. Writes rolled back after each run.

| Workload | Rows | Median ms before → after | Logical reads before → after |
| --- | ---: | ---: | ---: |
| Currency totals | 1 | 105.944 → 108.041 | 13,674 → 13,788 |
| Payment details | 6,728 | 123.198 → 62.293 | 8,931 → 4,602 |
| Overdue update | 89,737 | 4,284.483 → 4,229.104 | 642,617 → 642,388 |
| Payment inserts | 10,000 | 31.706 → 39.796 | 22,799 → 23,252.5 |

The report covers 1–3 February 2025, all products. This period has no complete calendar month. The overdue cutoff is 1 February. All 20 runs on both sides produced matching SHA-256 digests of ordered result rows or affected row counts. The update digest checks the count only.

The payment query retained its date OR. Oracle used both date indexes for range scans, reducing time by **49.4%** and reads by **48.5%**. The summary and overdue update showed no clear gain. Inserting 10,000 payments took **25.5%** longer. Additional indexes on claim reporting and policy issuance dates were unused and removed. These numbers describe one local workload.

[Before plans](plans/before/) · [After plans](plans/after/). The after-update plan was recaptured separately with the same predicate and cutoff after the original capture returned the statistics query. The update affected 89,737 rows and was rolled back. Both update plans have hash 713292931.

## Reproduction

Use a disposable Oracle instance on port 1538 with an empty `insurance` schema migrated through V10. Set `ORACLE_APP_PASSWORD` locally. For a fresh schema, run the application at the V10 revision with `--batch-job=overdue-payments --as-of=2020-01-01`. The benchmark user needs read access to `v$mystat`, `v$statname`, `v$sql` and the plan views used by `DBMS_XPLAN.DISPLAY_CURSOR`. Limit these grants to the benchmark instance.

Run [the seed script](seed-benchmark.sql) with SQL*Plus as the benchmark user. It checks for existing customers, creates the dataset and gathers statistics. From the repository root, set `$jar` to the Oracle JDBC jar path and run:

```powershell
java '-Duser.timezone=UTC' '-Doracle.jdbc.timezoneAsRegion=false' -cp $jar benchmarks/OracleBenchmark.java before > before.log
```

Apply [V11](../main-application/src/main/resources/db/migration/V11__index_payment_dates.sql) once on the same instance. Repeat the command with `after` and `after.log`. Compare the final column of the per-run records by workload and the `MEDIAN` lines. Each output directory contains the corresponding cursor plans. The runner reads the report and batch SQL from the Java sources, substitutes fixed date literals and applies the reporting row limit.
