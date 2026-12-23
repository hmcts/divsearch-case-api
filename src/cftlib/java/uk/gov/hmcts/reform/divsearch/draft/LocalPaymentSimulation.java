package uk.gov.hmcts.reform.divsearch.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.hash.Hashing;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import uk.gov.hmcts.ccd.sdk.type.YesOrNo;
import uk.gov.hmcts.reform.divsearch.ccd.DivSearchDefinition;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchCaseData;
import uk.gov.hmcts.reform.divsearch.ccd.model.DivSearchState;
import uk.gov.hmcts.reform.divsearch.ccd.model.PaymentStatus;
import uk.gov.hmcts.reform.divsearch.idam.IdamService;

import static uk.gov.hmcts.reform.divsearch.citizen.event.RequestPayment.REQUEST_PAYMENT;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_CONFLICT;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_NOT_FOUND;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.REQUEST_UPDATE_UNCONFIRMED;
import static uk.gov.hmcts.reform.divsearch.draft.DraftException.Code.WORKFLOW_UNAVAILABLE;
import static uk.gov.hmcts.reform.divsearch.draft.DraftSnapshot.isCaseReference;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentAttempt.RECORD_PAYMENT_ATTEMPT;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentServiceRequest.RECORD_PAYMENT_SERVICE_REQUEST;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.RecordPaymentSuccess.RECORD_PAYMENT_SUCCESS;
import static uk.gov.hmcts.reform.divsearch.systemupdate.event.SendNotification.SEND_NOTIFICATION;

@Service
public class LocalPaymentSimulation {
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private final CcdDraftGateway ccd;
    private final DraftOwnership ownership;
    private final IdamService idamService;
    private final ObjectMapper mapper;
    private final LocalCopyStore copyStore;
    private final String caseType;

    LocalPaymentSimulation(CcdDraftGateway ccd, DraftOwnership ownership, IdamService idamService,
        ObjectMapper mapper, LocalCopyStore copyStore,
        @Value("${divsearch.case-type-suffix}") String suffix) {
        this.ccd = ccd;
        this.ownership = ownership;
        this.idamService = idamService;
        this.mapper = mapper;
        this.copyStore = copyStore;
        this.caseType = DivSearchDefinition.caseTypeId(suffix);
    }

    public void complete(String reference, String requesterToken, String requesterId, String requesterEmail) {
        if (!isCaseReference(reference)) {
            throw new DraftException(REQUEST_NOT_FOUND);
        }
        String key = Hashing.sha256().hashString(reference + ":" + requesterId, StandardCharsets.UTF_8).toString();
        if (!inFlight.add(key)) {
            throw new DraftException(REQUEST_UPDATE_UNCONFIRMED);
        }
        try {
            var serviceToken = ccd.serviceToken();
            ownership.requireCreator(reference, requesterToken, requesterId, serviceToken);
            var systemUpdateUser = idamService.retrieveSystemUpdateUserDetails();
            new Simulation(reference, requesterToken, requesterEmail, key, serviceToken, systemUpdateUser.bearerToken())
                .run();
        } catch (CcdDraftGateway.Failure failure) {
            throw DraftException.fromCcdFailure(failure);
        } catch (IdamService.SystemUpdateAuthenticationException failure) {
            throw new DraftException(WORKFLOW_UNAVAILABLE, failure);
        } finally {
            inFlight.remove(key);
        }
    }

    private boolean canReadAwaitingPayment(String reference, String requester, String service) {
        try {
            if (ccd.readDraft(reference, requester, service).status()
                .state() != DivSearchState.AwaitingPayment) {
                throw new DraftException(REQUEST_CONFLICT);
            }
            return true;
        } catch (CcdDraftGateway.Failure failure) {
            if (failure.getReason() == CcdDraftGateway.Reason.NOT_FOUND) {
                return false;
            }
            throw failure;
        }
    }

    private final class Simulation {
        private final String reference;
        private final String requester;
        private final String email;
        private final String serviceReference;
        private final String attemptReference;
        private final String service;
        private final String systemUpdateToken;

        private Simulation(String reference, String requester, String email, String key,
            String service, String systemUpdateToken) {
            this.reference = reference;
            this.requester = requester;
            this.email = email;
            serviceReference = "CFTLIB-SR-" + key;
            attemptReference = "CFTLIB-RC-" + key;
            this.service = service;
            this.systemUpdateToken = systemUpdateToken;
        }

        private void run() {
            SavedRequest saved = read();
            if (completed(saved)) {
                return;
            }
            if (!canReadAwaitingPayment(reference, requester, service)) {
                throw new DraftException(REQUEST_NOT_FOUND);
            }
            checkEligible(saved);

            if (saved.data().getPayment().getPaymentStatus() == null) {
                if (saved.data().getPayment().getPaymentRequested() != YesOrNo.YES) {
                    saved = submit(REQUEST_PAYMENT, requester, Map.of(),
                        current -> current.data().getPayment().getPaymentRequested() == YesOrNo.YES);
                }
                if (saved.data().getPayment().getPaymentServiceRequestReference() == null) {
                    submit(RECORD_PAYMENT_SERVICE_REQUEST, systemUpdateToken,
                        Map.of("paymentServiceRequestReference", serviceReference),
                        current -> serviceReference
                            .equals(current.data().getPayment().getPaymentServiceRequestReference()));
                }
                saved = submit(RECORD_PAYMENT_ATTEMPT, systemUpdateToken, Map.of("paymentReference", attemptReference),
                    current -> matchesAttempt(current)
                        && current.data().getPayment().getPaymentStatus() == PaymentStatus.IN_PROGRESS);
            }
            if (saved.data().getPayment().getPaymentStatus() == PaymentStatus.IN_PROGRESS) {
                submit(RECORD_PAYMENT_SUCCESS, systemUpdateToken, Map.of("paymentReference", attemptReference),
                    this::paid);
            }
            var copy = copyStore.store(systemUpdateToken, caseType);
            submit(SEND_NOTIFICATION, systemUpdateToken, Map.of("copyDocument", copy, "copyLinkEmail",
                Map.of("sentTo", email, "sentAt", LocalDateTime.now(ZoneOffset.UTC).toString())), this::completed);
        }

        private void checkEligible(SavedRequest saved) {
            var source = saved.data().getSourceCase();
            var payment = saved.data().getPayment();
            var status = payment.getPaymentStatus();
            if (saved.state() != DivSearchState.AwaitingPayment || !StringUtils.hasText(email)
                || source == null || !StringUtils.hasText(source.getReference()) || source.getSource() == null
                || (payment.getPaymentServiceRequestReference() != null
                    && !serviceReference.equals(payment.getPaymentServiceRequestReference()))
                || (payment.getPaymentReference() != null && !attemptReference.equals(payment.getPaymentReference()))
                || (status != null && (!matchesAttempt(saved)
                    || !PaymentStatus.isInProgressOrSuccessful(status)))) {
                throw new DraftException(REQUEST_CONFLICT);
            }
        }

        private boolean matchesAttempt(SavedRequest saved) {
            var payment = saved.data().getPayment();
            return serviceReference.equals(payment.getPaymentServiceRequestReference())
                && attemptReference.equals(payment.getPaymentReference());
        }

        private boolean paid(SavedRequest saved) {
            return matchesAttempt(saved) && saved.data().getPayment().getPaymentStatus() == PaymentStatus.SUCCESS;
        }

        private boolean completed(SavedRequest saved) {
            return saved.state() == DivSearchState.Completed && paid(saved)
                && saved.data().getCopyDocument() != null && saved.data().getCopyLinkEmail() != null;
        }

        private SavedRequest submit(String event, String actor, Map<String, Object> data,
            Predicate<SavedRequest> accepted) {
            var failure = ccd.trySubmitEvent(reference, event, data, actor, service);
            // CCD may have written the event before a response was lost. Resume from the persisted result.
            SavedRequest saved = read();
            if (!accepted.test(saved)) {
                throw new DraftException(REQUEST_UPDATE_UNCONFIRMED, failure.orElse(null));
            }
            return saved;
        }

        private SavedRequest read() {
            try {
                var details = ccd.readCase(reference, systemUpdateToken, service);
                return new SavedRequest(DivSearchState.valueOf(details.getState()),
                    mapper.convertValue(details.getData(), DivSearchCaseData.class));
            } catch (IllegalArgumentException failure) {
                throw new DraftException(REQUEST_UPDATE_UNCONFIRMED, failure);
            }
        }
    }

    private record SavedRequest(DivSearchState state, DivSearchCaseData data) {
    }
}
