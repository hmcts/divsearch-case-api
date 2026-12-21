package uk.gov.hmcts.reform.divsearch.ccd.model.access;

import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.SetMultimap;
import uk.gov.hmcts.ccd.sdk.api.HasAccessControl;
import uk.gov.hmcts.ccd.sdk.api.HasRole;
import uk.gov.hmcts.ccd.sdk.api.Permission;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchRole;

public class CreatorEventFieldAccess implements HasAccessControl {
    @Override
    public SetMultimap<HasRole, Permission> getGrants() {
        return ImmutableSetMultimap.<HasRole, Permission>builder()
            .putAll(DivSearchRole.CREATOR, Permission.CRU)
            .build();
    }
}
