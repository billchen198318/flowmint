package org.qifu.fm.domain.externalapi;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

import org.qifu.base.exception.ServiceException;
import org.qifu.fm.entity.FmFormVersion;
import org.qifu.fm.service.IFmFormVersionService;

final class FmExternalFormVersions {
	private FmExternalFormVersions() {
	}

	/** Callers must verify the exact binding to an authorized published process before use. */
	static FmFormVersion find(IFmFormVersionService versions, String tenantId,
			String formId, Integer requested) throws ServiceException {
		if (requested != null && requested < 1) {
			return null;
		}
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("tenantId", tenantId);
		parameters.put("formId", formId);
		if (requested == null) {
			parameters.put("versionStatus", "PUBLISHED");
		} else {
			parameters.put("versionNo", requested);
		}
		return versions.selectListByParams(parameters).getValue().stream()
				.filter(version -> requested == null || requested.equals(version.getVersionNo()))
				.filter(version -> "PUBLISHED".equals(version.getVersionStatus())
						|| (requested != null && "RETIRED".equals(version.getVersionStatus())))
				.max(Comparator.comparing(FmFormVersion::getVersionNo)).orElse(null);
	}
}
