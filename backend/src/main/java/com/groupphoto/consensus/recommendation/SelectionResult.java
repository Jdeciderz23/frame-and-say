package com.groupphoto.consensus.recommendation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.groupphoto.consensus.authorization.Publications.Purpose;
import java.util.List;
import java.util.Objects;

/**
 * 选片结果契约，与 OpenAPI 的 {@code Selection} 响应一致。
 *
 * <p>确定性选择和效用计算见 #12。原因码仅汇总数量。
 *
 * <p>结果显式保留本次选片的授权用途（{@code purpose}）：同一套候选与评分在两个用途下会产生相同的选片序列，
 * 但用途是选片记录的归属，调用方必须能区分结果属于 {@code INTERNAL_SHARE} 还是 {@code PUBLIC_POST}（#12）。
 */
public record SelectionResult(
        Purpose purpose,
        List<String> selectedPhotoVersionIds,
        int requestedCount,
        boolean complete,
        List<ReasonCount> reasons,
        Metrics metrics,
        boolean stale) {

    /** 发起人刚生成的结果；生成时不存在“已失效”，故 {@code stale} 固定为 {@code false}。 */
    public SelectionResult(Purpose purpose, List<String> selectedPhotoVersionIds, int requestedCount,
                           boolean complete, List<ReasonCount> reasons, Metrics metrics) {
        this(purpose, selectedPhotoVersionIds, requestedCount, complete, reasons, metrics, false);
    }

    public SelectionResult {
        Objects.requireNonNull(purpose, "purpose");
        selectedPhotoVersionIds = List.copyOf(selectedPhotoVersionIds);
        reasons = List.copyOf(reasons);
        Objects.requireNonNull(metrics, "metrics");
    }

    /** 对外的汇总原因码，与 OpenAPI {@code Selection.reasons[].code} 保持一致。 */
    public enum ReasonCode {
        ROSTER_UNCONFIRMED,
        AUTHORIZATION_REQUIRED,
        INSUFFICIENT_CANDIDATES
    }

    public record ReasonCount(ReasonCode code, int photoCount) {
        public ReasonCount {
            Objects.requireNonNull(code, "code");
            if (photoCount < 0) {
                throw new IllegalArgumentException("photoCount must not be negative");
            }
        }
    }

    /**
     * 汇总指标。效用字段为 {@code null} 时，表示本轮未计算该指标。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Metrics(Integer eligiblePhotoCount, Double minimumMemberUtility, Double totalMemberUtility) {}
}
