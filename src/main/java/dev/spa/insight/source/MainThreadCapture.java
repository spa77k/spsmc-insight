package dev.spa.insight.source;

import java.util.Collection;
import java.util.UUID;

/**
 * メインスレッドでしか読めない相手から値を取るソース。
 * {@link #capture} をメインスレッドで呼んで不変の写しを作り、{@link SourceAdapter#collect} はその写しだけを読む。
 */
public interface MainThreadCapture {

    void capture(Collection<UUID> targets);
}
