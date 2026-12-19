package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Date;

import org.junit.jupiter.api.Test;

class FmDeactivationPeriodTest {
	private final Date now = new Date(1000);
	private final Date earlier = new Date(999);
	private final Date later = new Date(1001);

	@Test
	void preservesPeriodAtStart() {
		assertFalse(FmDeactivationPeriod.canShorten(new Date(1000), null, now));
		assertFalse(FmDeactivationPeriod.canShorten(now, later, now));
	}

	@Test
	void preservesFutureAndEndedPeriods() {
		assertFalse(FmDeactivationPeriod.canShorten(later, null, now));
		assertFalse(FmDeactivationPeriod.canShorten(earlier, now, now));
		assertFalse(FmDeactivationPeriod.canShorten(new Date(998), earlier, now));
	}

	@Test
	void shortensRunningPeriods() {
		assertTrue(FmDeactivationPeriod.canShorten(null, later, now));
		assertTrue(FmDeactivationPeriod.canShorten(earlier, null, now));
		assertTrue(FmDeactivationPeriod.canShorten(earlier, later, now));
	}
}
