package org.qifu.fm.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

// Run explicitly with -Dtest=FmQueryLoadIT. Timings describe this fixture only.
class FmQueryLoadIT {
    @Test
    @Timeout(180)
    void concurrentWorkspaceHistoryAndReportQueries() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MariaDB");
        try (var keep = source.getConnection()) {
            var db = new JdbcTemplate(source);
            db.execute("CREATE TABLE fm_process_def(TENANT_ID VARCHAR,PROCESS_DEF_ID VARCHAR,PROCESS_NAME VARCHAR)");
            db.execute("INSERT INTO fm_process_def VALUES ('T','P','QA')");
            db.execute("CREATE TABLE fm_form_def(TENANT_ID VARCHAR,FORM_ID VARCHAR,FORM_NAME VARCHAR)");
            db.execute("INSERT INTO fm_form_def VALUES ('T','F','QA')");
            db.execute("CREATE TABLE fm_form_data(TENANT_ID VARCHAR,FORM_DATA_ID INT PRIMARY KEY,FORM_ID VARCHAR,OWNER_ACCOUNT VARCHAR)");
            db.execute("""
                    CREATE TABLE fm_process_instance(TENANT_ID VARCHAR,PROCESS_DEF_ID VARCHAR,PROCESS_INSTANCE_ID INT PRIMARY KEY,
                       FORM_DATA_ID INT,INITIATOR_ACCOUNT VARCHAR,INSTANCE_STATUS VARCHAR,START_DATE TIMESTAMP,
                       END_DATE TIMESTAMP,BUSINESS_KEY VARCHAR,DOCUMENT_NUMBER VARCHAR)
                    """);
            db.execute("""
                    CREATE TABLE fm_task_action(OID INT PRIMARY KEY,TENANT_ID VARCHAR,PROCESS_INSTANCE_ID INT,
                       ACTOR_ACCOUNT VARCHAR,TASK_ID VARCHAR,ACTION_TYPE VARCHAR,ACTION_DATE TIMESTAMP,OUTCOME VARCHAR)
                    """);
            db.execute("CREATE TABLE fm_notification(TENANT_ID VARCHAR,RECIPIENT_ACCOUNT VARCHAR,CHANNEL_TYPE VARCHAR,READ_DATE TIMESTAMP)");
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmProcessInstanceMapper.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmNotificationMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var processes = session.getMapper(FmProcessInstanceMapper.class);
            var notifications = session.getMapper(FmNotificationMapper.class);
            int previous = 0;
            for (int users : new int[] {1, 2, 4}) {
                int rows = 100 * users * users;
                String range = " FROM SYSTEM_RANGE(" + (previous + 1) + "," + rows + ")";
                db.execute("INSERT INTO fm_form_data SELECT 'T',X,'F','u'||MOD(X,4)" + range);
                db.execute("INSERT INTO fm_notification SELECT 'T','u'||MOD(X,4),'IN_APP',NULL" + range);
                db.execute("""
                        INSERT INTO fm_process_instance SELECT 'T','P',X,X,'u'||MOD(X,4),
                        CASE WHEN MOD(X,2)=0 THEN 'COMPLETED' ELSE 'RUNNING' END,
                        TIMESTAMP '2026-01-01 00:00:00', CASE WHEN MOD(X,2)=0 THEN TIMESTAMP '2026-01-01 01:00:00' END,X,X
                        """ + range);
                previous = rows;
                var barrier = new CyclicBarrier(users);
                var futures = new ArrayList<Future<ArrayList<Long>>>();
                try (var pool = Executors.newFixedThreadPool(users)) {
                    for (int i = 0; i < users; i++) {
                        String actor = "u" + i;
                        futures.add(pool.submit(() -> {
                            var params = new HashMap<String, Object>();
                            params.put("tenantId", "T");
                            params.put("account", actor);
                            params.put("recipientAccount", actor);
                            params.put("startDate", Timestamp.valueOf("2026-01-01 00:00:00"));
                            params.put("endDate", Timestamp.valueOf("2026-01-02 00:00:00"));
                            params.put("limit", 20);
                            params.put("offset", 0);
                            var samples = new ArrayList<Long>();
                            barrier.await(10, TimeUnit.SECONDS);
                            for (int round = 0; round < 200; round++) {
                                long start = System.nanoTime();
                                assertEquals(rows / 4, notifications.countUnread(params));
                                assertEquals(rows / 4, processes.countUserHistory(params));
                                var page = processes.selectUserHistory(params);
                                assertEquals(20, page.size());
                                for (var row : page) assertEquals(actor, row.getOwnerAccount());
                                var summary = processes.selectOperationsSummary(params);
                                assertEquals(rows, summary.getTotalProcesses());
                                assertEquals(rows / 2, summary.getCompletedProcesses());
                                assertEquals(rows / 2, summary.getRunningProcesses());
                                samples.add(System.nanoTime() - start);
                            }
                            return samples;
                        }));
                    }
                    var all = new ArrayList<Long>();
                    for (var future : futures) all.addAll(future.get());
                    all.sort(Long::compare);
                    var runtime = Runtime.getRuntime();
                    System.out.printf("T60 rows=%d users=%d samples=%d p50=%.2fms p95=%.2fms heap=%dMiB%n",
                            rows, users, all.size(), all.get((all.size()-1)/2)/1e6,
                            all.get((int)Math.ceil(all.size() * .95)-1)/1e6,
                            (runtime.totalMemory()-runtime.freeMemory())/1048576);
                }
            }
        }
    }
}
