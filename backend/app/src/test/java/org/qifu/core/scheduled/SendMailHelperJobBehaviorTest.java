package org.qifu.core.scheduled;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.UnsupportedEncodingException;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.qifu.core.entity.TbSysMailHelper;
import org.qifu.core.service.ISysMailHelperService;
import org.qifu.fm.entity.FmNotification;
import org.qifu.fm.service.IFmNotificationService;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mail.MailException;

import jakarta.mail.MessagingException;

class SendMailHelperJobBehaviorTest {

	@Test
	void overlappingSendersAndStaleScansDeliverOneMail() throws Exception {
		var fixture = fixture("PENDING", 0);
		var entered = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		var sent = new AtomicInteger();
		var jdbc = fixture.jdbcTemplate.getJdbcTemplate();
		when(fixture.mailHelperService.update(any())).thenAnswer(call -> {
			jdbc.update("UPDATE tb_sys_mail_helper SET SUCCESS_FLAG='Y' WHERE MAIL_ID='MAIL-1'");
			return null;
		});
		class Sender extends SendMailHelperJob {
			Sender() {
				super(fixture.mailHelperService, fixture.notificationService, fixture.jdbcTemplate, fixture.manager());
			}
			@Override void send(TbSysMailHelper mail) {
				if (sent.incrementAndGet() == 1) {
					entered.countDown();
					try {
						assertTrue(release.await(10, TimeUnit.SECONDS));
					} catch (InterruptedException e) {
						throw new AssertionError(e);
					}
				}
			}
		}
		var first = new Sender();
		var second = new Sender();
		try (var pool = Executors.newFixedThreadPool(2)) {
			var sending = pool.submit(() -> first.process(fixture.mail));
			try {
				assertTrue(entered.await(5, TimeUnit.SECONDS));
				pool.submit(() -> second.process(fixture.mail)).get(5, TimeUnit.SECONDS);
				assertEquals(1, sent.get());
			} finally {
				release.countDown();
			}
			sending.get(5, TimeUnit.SECONDS);
			second.process(fixture.mail);
			assertEquals(1, sent.get());
			verify(fixture.notificationService).markDelivered(eq("A01"), eq("NOTIFY-1"), eq("MAIL-1"), any());
		}
	}

	@Test
	void stopsAfterThirdFlowMintFailureAndPersistsEveryAttempt() {
		Fixture fixture = fixture("PENDING", 0);
		SendMailHelperJob job = fixture.failingJob();

		job.process(fixture.mail);

		verify(fixture.notificationService, times(3)).markDeliveryAttemptFailed(
				eq("A01"), eq("NOTIFY-1"), eq("MAIL-1"), any(), any(),
				eq(3), any());
		verify(fixture.notificationService, never()).markDelivered(
				any(), any(), any(), any());
	}

	@Test
	void doesNotSendNotificationAlreadyMarkedFailed() {
		Fixture fixture = fixture("FAILED", 3);
		SendMailHelperJob job = fixture.successJob();

		job.process(fixture.mail);

		verify(fixture.mailHelperService, never()).update(any());
		verify(fixture.notificationService, never()).markDelivered(
				any(), any(), any(), any());
	}

	@Test
	void successfulDeliveryUpdatesQifuAndFlowMint() throws Exception {
		Fixture fixture = fixture("PENDING", 1);
		SendMailHelperJob job = fixture.successJob();

		job.process(fixture.mail);

		verify(fixture.mailHelperService).update(fixture.mail);
		verify(fixture.notificationService).markDelivered(
				eq("A01"), eq("NOTIFY-1"), eq("MAIL-1"), any());
	}

	@SuppressWarnings("unchecked")
	private Fixture fixture(String status, int retryCount) {
		ISysMailHelperService<TbSysMailHelper, String> mailService =
				mock(ISysMailHelperService.class);
		IFmNotificationService notificationService =
				mock(IFmNotificationService.class);
		var jdbcTemplate = new NamedParameterJdbcTemplate(new DriverManagerDataSource(
				"jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
		jdbcTemplate.getJdbcTemplate().execute(
				"CREATE TABLE tb_sys_mail_helper (MAIL_ID VARCHAR PRIMARY KEY, SUCCESS_FLAG CHAR)");
		jdbcTemplate.getJdbcTemplate().update("INSERT INTO tb_sys_mail_helper VALUES ('MAIL-1','N')");
		TbSysMailHelper mail = new TbSysMailHelper();
		mail.setMailId("MAIL-1");
		mail.setRetainFlag("Y");
		FmNotification notification = new FmNotification();
		notification.setTenantId("A01");
		notification.setNotificationId("NOTIFY-1");
		notification.setProviderMessageId("MAIL-1");
		notification.setDeliveryStatus(status);
		notification.setRetryCount(retryCount);
		when(notificationService.findEmailByProviderMessageId("MAIL-1"))
				.thenReturn(notification);
		return new Fixture(mailService, notificationService, jdbcTemplate, mail);
	}

	private record Fixture(
			ISysMailHelperService<TbSysMailHelper, String> mailHelperService,
			IFmNotificationService notificationService,
			NamedParameterJdbcTemplate jdbcTemplate,
			TbSysMailHelper mail) {

		DataSourceTransactionManager manager() {
			return new DataSourceTransactionManager(jdbcTemplate.getJdbcTemplate().getDataSource());
		}

		SendMailHelperJob failingJob() {
			return new SendMailHelperJob(mailHelperService, notificationService,
					jdbcTemplate, manager()) {
				@Override
				void send(TbSysMailHelper ignored)
						throws MailException, UnsupportedEncodingException,
						MessagingException {
					throw new MessagingException("smtp unavailable");
				}

				@Override
				boolean pause() {
					return true;
				}
			};
		}

		SendMailHelperJob successJob() {
			return new SendMailHelperJob(mailHelperService, notificationService,
					jdbcTemplate, manager()) {
				@Override
				void send(TbSysMailHelper ignored) {
					// Successful test transport.
				}
			};
		}
	}
}
