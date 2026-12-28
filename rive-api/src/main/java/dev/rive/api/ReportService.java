package dev.rive.api;

import java.util.*;
import java.util.concurrent.CompletionStage;

public interface ReportService {
    record Report(UUID id, String creator, String target, String category, String reason, int priority,
                  long created, String assignee, long resolved, String resolution, String server, String evidence) {}
    CompletionStage<List<Report>> open(int offset);
    CompletionStage<Optional<Report>> report(UUID id);
}
