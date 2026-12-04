package com.groupphoto.consensus.recommendation;

import static org.assertj.core.api.Assertions.assertThat;

import com.groupphoto.consensus.authorization.Publications.Eligibility;
import com.groupphoto.consensus.authorization.Publications.Purpose;
import com.groupphoto.consensus.authorization.Publications.Reason;
import com.groupphoto.consensus.recommendation.SelectionInput.Candidate;
import com.groupphoto.consensus.recommendation.SelectionInput.EventMember;
import com.groupphoto.consensus.recommendation.SelectionInput.Preference;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * NFR-02 小规模推荐响应时间（#46）。
 *
 * <p>用固定种子构造「10 名成员 × 100 张照片」的完整评分与授权输入，对纯算法
 * {@link FairSelector#select} 预热 10 次后连续计时 100 次，升序取第 95 个样本（P95），
 * 断言不超过 1 秒。原始耗时与机器 / JVM 配置写入 {@code target/performance/nfr02-samples.txt}，
 * 便于团队复核，不污染仓库。
 *
 * <p>本测试只衡量纯算法耗时，不含上传、网络、数据库或页面渲染；阈值 1 秒为拟定值，
 * 最终确认见 D-07 评审结论。
 */
class RecommendationPerformanceTest {

    private static final long SEED = 20261204L;
    private static final int MEMBER_COUNT = 10;
    private static final int PHOTO_COUNT = 100;
    private static final int REQUESTED_COUNT = 10;
    private static final int WARMUP_RUNS = 10;
    private static final int MEASURED_RUNS = 100;
    private static final long ONE_SECOND_NANOS = 1_000_000_000L;

    @Test
    void p95UnderOneSecondForFixedTenMemberHundredPhotoInput() throws IOException {
        SelectionInput input = buildInput();

        // 预热，触发 JIT，避免把首次编译成本计入样本。
        for (int i = 0; i < WARMUP_RUNS; i++) {
            FairSelector.select(input);
        }

        long[] samplesNs = new long[MEASURED_RUNS];
        for (int i = 0; i < MEASURED_RUNS; i++) {
            long start = System.nanoTime();
            FairSelector.select(input);
            samplesNs[i] = System.nanoTime() - start;
        }

        long[] sorted = samplesNs.clone();
        Arrays.sort(sorted);
        // 升序第 95 个样本：0.95 * 100 = 95，索引 94（从 0 起）。
        int p95Index = (int) Math.ceil(0.95 * MEASURED_RUNS) - 1;
        long p95Ns = sorted[p95Index];

        long minNs = sorted[0];
        long maxNs = sorted[MEASURED_RUNS - 1];
        long medianNs = sorted[MEASURED_RUNS / 2];
        long meanNs = Arrays.stream(samplesNs).sum() / MEASURED_RUNS;

        writeReport(samplesNs, p95Ns, minNs, medianNs, maxNs, meanNs);
        printSummary(p95Ns, minNs, medianNs, maxNs, meanNs);

        assertThat(p95Ns).isLessThan(ONE_SECOND_NANOS);
    }

    /**
     * 固定种子构造完整输入。授权结论按序号取模分布，覆盖入选、拒绝、待确认与名单未确认四种结论；
     * 评分矩阵完整（每位成员 × 每个候选版本各一条），约 10% 为显式未评分（{@code null}）。
     */
    private static SelectionInput buildInput() {
        Random random = new Random(SEED);

        List<EventMember> members = new ArrayList<>();
        for (int m = 0; m < MEMBER_COUNT; m++) {
            members.add(new EventMember("member-" + m));
        }

        List<Candidate> candidates = new ArrayList<>();
        List<Preference> preferences = new ArrayList<>();
        for (int c = 0; c < PHOTO_COUNT; c++) {
            String photoId = "photo-" + c;
            String versionId = "version-" + c;
            Eligibility authorization = switch (c % 10) {
                case 7 -> new Eligibility(false, Reason.CONSENT_DENIED);
                case 8 -> new Eligibility(false, Reason.CONSENT_PENDING);
                case 9 -> new Eligibility(false, Reason.ROSTER_UNCONFIRMED);
                default -> new Eligibility(true, Reason.ELIGIBLE);
            };
            candidates.add(new Candidate(photoId, versionId, 3, authorization));

            for (int m = 0; m < MEMBER_COUNT; m++) {
                int roll = random.nextInt(10);
                Integer score = roll == 0 ? null : random.nextInt(3) - 1; // -1 / 0 / 1
                preferences.add(new Preference("member-" + m, versionId, score));
            }
        }

        return new SelectionInput("event-46", Purpose.INTERNAL_SHARE, REQUESTED_COUNT,
                members, candidates, preferences);
    }

    private static void writeReport(long[] samplesNs, long p95Ns, long minNs, long medianNs, long maxNs, long meanNs)
            throws IOException {
        Path report = Path.of("target", "performance", "nfr02-samples.txt");
        Files.createDirectories(report.getParent());
        StringBuilder sb = new StringBuilder();
        sb.append("# NFR-02 小规模推荐响应时间 · 原始计时样本\n");
        sb.append("seed=").append(SEED).append('\n');
        sb.append("members=").append(MEMBER_COUNT).append('\n');
        sb.append("photos=").append(PHOTO_COUNT).append('\n');
        sb.append("requestedCount=").append(REQUESTED_COUNT).append('\n');
        sb.append("warmupRuns=").append(WARMUP_RUNS).append('\n');
        sb.append("measuredRuns=").append(MEASURED_RUNS).append('\n');
        sb.append("os.name=").append(System.getProperty("os.name")).append('\n');
        sb.append("os.arch=").append(System.getProperty("os.arch")).append('\n');
        sb.append("os.version=").append(System.getProperty("os.version")).append('\n');
        sb.append("java.version=").append(System.getProperty("java.version")).append('\n');
        sb.append("java.vendor=").append(System.getProperty("java.vendor")).append('\n');
        sb.append("java.vm.name=").append(System.getProperty("java.vm.name")).append('\n');
        sb.append("maxMemoryBytes=").append(Runtime.getRuntime().maxMemory()).append('\n');
        sb.append("# 原始耗时（纳秒，按测量顺序）\n");
        for (long sample : samplesNs) {
            sb.append(sample).append('\n');
        }
        sb.append("# 统计（纳秒）\n");
        sb.append("p95_ns=").append(p95Ns).append('\n');
        sb.append("min_ns=").append(minNs).append('\n');
        sb.append("median_ns=").append(medianNs).append('\n');
        sb.append("max_ns=").append(maxNs).append('\n');
        sb.append("mean_ns=").append(meanNs).append('\n');
        Files.writeString(report, sb, StandardCharsets.UTF_8);
    }

    private static void printSummary(long p95Ns, long minNs, long medianNs, long maxNs, long meanNs) {
        System.out.printf(
                "[NFR-02] seed=%d members=%d photos=%d requested=%d warmup=%d runs=%d%n",
                SEED, MEMBER_COUNT, PHOTO_COUNT, REQUESTED_COUNT, WARMUP_RUNS, MEASURED_RUNS);
        System.out.printf(
                "[NFR-02] os=%s %s %s | java=%s %s (%s)%n",
                System.getProperty("os.name"), System.getProperty("os.arch"),
                System.getProperty("os.version"), System.getProperty("java.version"),
                System.getProperty("java.vendor"), System.getProperty("java.vm.name"));
        System.out.printf(
                "[NFR-02] p95=%.3f ms (%.0f ns) | min=%.3f ms | median=%.3f ms | max=%.3f ms | mean=%.3f ms%n",
                p95Ns / 1_000_000.0, (double) p95Ns,
                minNs / 1_000_000.0, medianNs / 1_000_000.0, maxNs / 1_000_000.0, meanNs / 1_000_000.0);
    }
}
