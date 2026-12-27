package com.circleup.admin_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.circleup.admin_service.entity.ModerationActionType;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.exception.InvalidReportStateTransitionException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ReportStateMachineTest {

    private final ReportStateMachine stateMachine = new ReportStateMachine();

    static Stream<Arguments> permittedTransitions() {
        return Stream.of(
                Arguments.of(ReportStatus.PENDING, ReportStatus.UNDER_REVIEW),
                Arguments.of(ReportStatus.PENDING, ReportStatus.APPROVED),
                Arguments.of(ReportStatus.PENDING, ReportStatus.DISMISSED),
                Arguments.of(ReportStatus.UNDER_REVIEW, ReportStatus.APPROVED),
                Arguments.of(ReportStatus.UNDER_REVIEW, ReportStatus.DISMISSED),
                Arguments.of(ReportStatus.UNDER_REVIEW, ReportStatus.PENDING)
        );
    }

    static Stream<Arguments> forbiddenTransitions() {
        return Stream.of(
                Arguments.of(ReportStatus.PENDING, ReportStatus.PENDING),
                Arguments.of(ReportStatus.UNDER_REVIEW, ReportStatus.UNDER_REVIEW),
                Arguments.of(ReportStatus.APPROVED, ReportStatus.APPROVED),
                Arguments.of(ReportStatus.APPROVED, ReportStatus.PENDING),
                Arguments.of(ReportStatus.APPROVED, ReportStatus.UNDER_REVIEW),
                Arguments.of(ReportStatus.APPROVED, ReportStatus.DISMISSED),
                Arguments.of(ReportStatus.DISMISSED, ReportStatus.DISMISSED),
                Arguments.of(ReportStatus.DISMISSED, ReportStatus.PENDING),
                Arguments.of(ReportStatus.DISMISSED, ReportStatus.UNDER_REVIEW),
                Arguments.of(ReportStatus.DISMISSED, ReportStatus.APPROVED)
        );
    }

    @ParameterizedTest
    @MethodSource("permittedTransitions")
    void permitsAllValidTransitions(ReportStatus from, ReportStatus to) {
        assertThatCode(() -> stateMachine.validateTransition(from, to)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @MethodSource("forbiddenTransitions")
    void rejectsAllForbiddenAndTerminalTransitions(ReportStatus from, ReportStatus to) {
        assertThatThrownBy(() -> stateMachine.validateTransition(from, to))
                .isInstanceOf(InvalidReportStateTransitionException.class);
    }

    @Test
    void rejectsNullStatesAndMapsActionTypesAndReasonPolicy() {
        assertThatThrownBy(() -> stateMachine.validateTransition(null, ReportStatus.PENDING))
                .isInstanceOf(InvalidReportStateTransitionException.class);
        assertThatThrownBy(() -> stateMachine.validateTransition(ReportStatus.PENDING, null))
                .isInstanceOf(InvalidReportStateTransitionException.class);

        assertThat(stateMachine.actionTypeForTransition(ReportStatus.UNDER_REVIEW))
                .isEqualTo(ModerationActionType.START_REVIEW);
        assertThat(stateMachine.actionTypeForTransition(ReportStatus.PENDING))
                .isEqualTo(ModerationActionType.RELEASE_TO_QUEUE);
        assertThat(stateMachine.actionTypeForTransition(ReportStatus.APPROVED))
                .isEqualTo(ModerationActionType.APPROVE_REPORT);
        assertThat(stateMachine.actionTypeForTransition(ReportStatus.DISMISSED))
                .isEqualTo(ModerationActionType.DISMISS_REPORT);

        assertThat(stateMachine.requiresReason(ReportStatus.UNDER_REVIEW)).isFalse();
        assertThat(stateMachine.requiresReason(ReportStatus.PENDING)).isTrue();
        assertThat(stateMachine.requiresReason(ReportStatus.APPROVED)).isTrue();
        assertThat(stateMachine.requiresReason(ReportStatus.DISMISSED)).isTrue();
    }
}
