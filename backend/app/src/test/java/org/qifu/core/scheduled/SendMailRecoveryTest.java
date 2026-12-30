package org.qifu.core.scheduled;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.qifu.core.entity.TbSysMailHelper;
import org.qifu.core.mapper.TbSysMailHelperMapper;
import org.qifu.core.service.impl.SysMailHelperServiceImpl;
import org.qifu.fm.mapper.FmNotificationMapper;
import org.qifu.fm.service.impl.FmNotificationServiceImpl;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.MailSendException;

class SendMailRecoveryTest {

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void retriesOnlyWhenDueAndSyncsTerminalState(int failures) throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MariaDB");
        try (var keepAlive = source.getConnection()) {
            var template = new NamedParameterJdbcTemplate(source);
            var jdbc = template.getJdbcTemplate();
            jdbc.execute("""
                    CREATE TABLE fm_notification (OID VARCHAR PRIMARY KEY, TENANT_ID VARCHAR,
                      NOTIFICATION_ID VARCHAR, RECIPIENT_ACCOUNT VARCHAR, CHANNEL_TYPE VARCHAR,
                      EVENT_TYPE VARCHAR, SUBJECT VARCHAR, CONTENT_TEXT VARCHAR, REFERENCE_TYPE VARCHAR,
                      REFERENCE_ID VARCHAR, DELIVERY_STATUS VARCHAR, RETRY_COUNT INT, NEXT_RETRY_DATE TIMESTAMP,
                      SENT_DATE TIMESTAMP, READ_DATE TIMESTAMP, LAST_ERROR VARCHAR, PROVIDER_MESSAGE_ID VARCHAR,
                      CUSERID VARCHAR, CDATE TIMESTAMP, UUSERID VARCHAR, UDATE TIMESTAMP)
                    """);
            jdbc.execute("""
                    CREATE TABLE tb_sys_mail_helper (OID VARCHAR PRIMARY KEY, MAIL_ID VARCHAR,
                      SUCCESS_FLAG VARCHAR, SUCCESS_TIME TIMESTAMP, RETAIN_FLAG VARCHAR,
                      UUSERID VARCHAR, UDATE TIMESTAMP)
                    """);
            jdbc.update("""
                    INSERT INTO fm_notification (OID,TENANT_ID,NOTIFICATION_ID,CHANNEL_TYPE,
                      DELIVERY_STATUS,RETRY_COUNT,PROVIDER_MESSAGE_ID)
                    VALUES ('n','T','N1','EMAIL','PENDING',0,'M1')
                    """);
            jdbc.update("INSERT INTO tb_sys_mail_helper (OID,MAIL_ID,SUCCESS_FLAG,RETAIN_FLAG) VALUES ('m','M1','N','Y')");
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setMapperLocations(new ClassPathResource("org/qifu/core/mapper/DB1Config.xml"),
                    new ClassPathResource("org/qifu/core/mapper/TbSysMailHelperMapper.xml"),
                    new ClassPathResource("org/qifu/fm/mapper/FmNotificationMapper.xml"));
            var session = new SqlSessionTemplate(factory.getObject());
            var notifications = new FmNotificationServiceImpl(session.getMapper(FmNotificationMapper.class));
            var mails = new SysMailHelperServiceImpl(session.getMapper(TbSysMailHelperMapper.class));
            var attempts = new AtomicInteger();
            var job = new SendMailHelperJob(mails, notifications, template, new DataSourceTransactionManager(source)) {
                @Override void send(TbSysMailHelper mail) {
                    if (attempts.incrementAndGet() <= failures) throw new MailSendException("SMTP unavailable");
                }
                @Override boolean pause() { return false; }
            };
            var mail = new TbSysMailHelper();
            mail.setOid("m");
            mail.setMailId("M1");
            mail.setRetainFlag("Y");
            for (int i = 1; i <= failures; i++) {
                job.process(mail);
                var pending = notifications.findEmailByProviderMessageId("M1");
                assertEquals(i, pending.getRetryCount());
                assertNotNull(pending.getLastError());
                assertNull(pending.getSentDate());
                if (i == 3) break;
                assertEquals("PENDING", pending.getDeliveryStatus());
                assertNotNull(pending.getNextRetryDate());
                job.process(mail);
                assertEquals(i, attempts.get());
                jdbc.update("UPDATE fm_notification SET NEXT_RETRY_DATE = TIMESTAMP '2000-01-01 00:00:00' WHERE OID='n'");
            }
            job.process(mail);
            job.process(mail);
            var result = notifications.findEmailByProviderMessageId("M1");
            boolean delivered = failures < 3;
            assertEquals(Math.min(3, failures + 1), attempts.get());
            assertEquals(delivered ? "SENT" : "FAILED", result.getDeliveryStatus());
            assertEquals(failures, result.getRetryCount());
            assertEquals(delivered, result.getSentDate() != null);
            assertEquals(delivered ? "Y" : "N", jdbc.queryForObject("SELECT SUCCESS_FLAG FROM tb_sys_mail_helper", String.class));
            assertNull(result.getNextRetryDate());
        }
    }
}
