package org.qifu.fm.logic.impl;

import java.util.Date;

final class FmDeactivationPeriod {
	private FmDeactivationPeriod() {
	}

	static boolean canShorten(Date from, Date to, Date now) {
		return (from == null || from.before(now)) && (to == null || to.after(now));
	}
}
