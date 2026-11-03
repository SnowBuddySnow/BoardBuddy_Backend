# Korean event DATETIME persistence

MySQL DATETIME columns contain Korean wall-clock fields. The HTTP LocalDateTime contract also represents Asia/Seoul wall-clock time; UTC/offset timestamps remain converted by the web formatter when explicitly supplied.

The deployed JVM used UTC while Connector/J used serverTimezone=Asia/Seoul. Hibernate's legacy java.sql.Timestamp bridge shifted a raw database 2026-11-06 00:00 to API 2026-11-05T15:00:00. In the opposite direction, an API input of 09:00 was stored as 18:00. A save/read round trip alone hid this error.

Enable Hibernate direct JDBC java.time binding/extraction so LocalDateTime maps directly to DATETIME. Set both runtime images to Asia/Seoul for JVM-generated timestamps and remaining LocalDateTime.now calls. The runtime setting and direct mapping are complementary; direct mapping is verified even in a UTC JVM.

Regression tests compare API writes to DATE_FORMAT of physical database fields and raw SQL midnight schedules to both member and dashboard HTTP responses. Tests use disposable MySQL 8.4. Remove the permission suite's global timezone mutation to avoid masking mismatched runtime zones elsewhere.

No schema, database view, row migration, or event timestamp update is included. Existing rows are read as stored. Historical values previously written through the broken API may already contain a shifted wall time; any correction to those rows requires separate evidence and approval. The production union events 3/4/5 were created directly with 2026-11-06/07/08 00:00 and require no row change.

Release through develop and verify staging raw DATETIME against API and browser values, then promote develop to main. Preserve backup, Atlas dry-run/apply/convergence, stable MySQL volume, ddl-auto=validate and exact-revision health checks.

References: https://docs.hibernate.org/orm/7.1/javadocs/org/hibernate/cfg/MappingSettings.html#JAVA_TIME_USE_DIRECT_JDBC and https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-datetime-types-processing.html
