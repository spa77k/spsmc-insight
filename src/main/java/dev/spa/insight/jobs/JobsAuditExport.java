package dev.spa.insight.jobs;

import dev.spa.insight.export.JsonLines;
import dev.spa.insight.storage.Database;
import dev.spa.insight.util.Json;
import dev.spa.insight.util.TimeUtil;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.*;

public final class JobsAuditExport {
    private JobsAuditExport() {}
    public static List<File> write(Database db, File directory, long from, long to) throws SQLException, IOException {
        File detail = new File(directory, "jobs-audit.jsonl");
        Map<String, Long> counts = new TreeMap<>();
        Map<String, BigDecimal> jobPlanned = new TreeMap<>();
        try (JsonLines out = new JsonLines(detail);
             var s = db.prepare("SELECT " + JobsAuditStore.COLUMNS
                     + " FROM jobs_audit WHERE occurred_at >= ? AND occurred_at < ? ORDER BY occurred_at,id", from, to);
             var rs = s.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> row = JobsAuditStore.row(rs);
                out.write(row);
                counts.merge(row.get("phase") + "/" + row.get("status"), 1L, Long::sum);
                if ("pre_payment".equals(row.get("phase")) && row.get("planned_money") != null)
                    jobPlanned.merge(Objects.toString(row.get("job"), "unknown"),
                            new BigDecimal((String) row.get("planned_money")), BigDecimal::add);
            }
        }
        Map<String, Object> summary = Json.obj();
        summary.put("window_start", TimeUtil.stamp(from));
        summary.put("window_end", TimeUtil.stamp(to));
        summary.put("counts", counts);
        summary.put("planned_money_by_job", jobPlanned);
        summary.put("income_by_job", null);
        summary.put("limitations", List.of(
                "Pre-payment and batch amounts are observations, not confirmed deposits; do not add them together.",
                "No exact action/batch correlation or limit-reduction reason is exposed; unknown fields remain null.",
                "Quest command rewards, taxes paid to server accounts, and unrelated transfers are excluded."));
        File totals = new File(directory, "jobs-summary.json");
        Files.writeString(totals.toPath(), Json.writePretty(summary), StandardCharsets.UTF_8);
        return List.of(detail, totals);
    }
}
