package dev.mobilecodex.app.core;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;
import static dev.mobilecodex.app.core.Json.obj;
import static dev.mobilecodex.app.core.Texts.t;

/** Read-only comparison of explicitly granted linked checkouts. Never check out, stage or apply. */
final class WorktreeReview {
    private static final int LIMIT = 500;
    private record Checkout(File root, File common, String head) {}
    private record Listing(Checkout source, Checkout target, String token, Set<String> paths, long created) {}
    private final ChangeReview.Runner runner;
    private Listing last;

    WorktreeReview(ChangeReview.Runner runner) { this.runner = runner; }

    private String git(File root, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("--no-optional-locks", "-c", "core.fsmonitor=false",
            "-c", "core.hooksPath=/dev/null", "-c", "submodule.recurse=false"));
        Collections.addAll(command, args);
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(runner.run(root, command))).toString();
    }

    private static IOException invalid() {
        return new IOException(t("같은 Git 저장소에 연결된 서로 다른 Worktree의 최상위 폴더를 선택해 주세요."));
    }

    private Checkout checkout(File folder) throws Exception {
        File root = folder.getCanonicalFile();
        if (!root.isDirectory() || !new File(root, ".git").exists()) throw invalid();
        String[] info = git(root, "rev-parse", "--path-format=absolute", "--show-toplevel",
            "--git-common-dir", "HEAD").split("\\r?\\n");
        if (info.length != 3 || !new File(info[0]).getCanonicalFile().equals(root)
                || !info[2].matches("[0-9a-f]{40}|[0-9a-f]{64}")) throw invalid();
        return new Checkout(root, new File(info[1]).getCanonicalFile(), info[2]);
    }

    // Match complete path names, including spaces. A shared path is a review hint, not a merge verdict.
    private void paths(Checkout tree, String base, Set<String> filter, Set<String> output) throws Exception {
        for (boolean untracked : new boolean[]{false, true}) {
            String names = untracked
                ? git(tree.root(), "ls-files", "--others", "--exclude-standard", "-z", "--", ".")
                : git(tree.root(), "diff", "--no-ext-diff", "--no-textconv", "--no-renames", "--ignore-submodules=all",
                    "--name-only", "-z", base, "--", ".");
            for (int start = 0; start < names.length();) {
                int end = names.indexOf('\0', start);
                if (end < 0) throw invalid();
                String path = names.substring(start, end);
                start = end + 1;
                if (path.isBlank() || path.endsWith("/") || (filter != null && !filter.contains(path))) continue;
                output.add(path);
                if (output.size() > LIMIT) return;
            }
        }
    }

    JSONObject list(File root, File other) throws Exception {
        last = null;
        Checkout source = checkout(root), target = checkout(other);
        if (!source.common().equals(target.common()) || source.root().toPath().startsWith(target.root().toPath())
                || target.root().toPath().startsWith(source.root().toPath())) throw invalid();
        Set<String> changed = new LinkedHashSet<>(), shared = new HashSet<>();
        paths(target, source.head(), null, changed);
        if (!changed.isEmpty()) paths(source, source.head(), changed, shared);
        JSONArray entries = new JSONArray();
        Set<String> allowed = new HashSet<>();
        for (String path : changed) {
            if (entries.length() == LIMIT) break;
            entries.put(obj("path", path, "overlap", shared.contains(path)));
            allowed.add(path);
        }
        String token = UUID.randomUUID().toString();
        last = new Listing(source, target, token, allowed, System.nanoTime());
        return obj("entries", entries, "reviewId", token, "base", source.head(), "targetHead", target.head(),
            "truncated", changed.size() > LIMIT);
    }

    String verifiedBase(File root, File other, String token, String path) throws Exception {
        Listing view = last;
        if (view == null || !view.token().equals(token) || !view.paths().contains(path)
                || System.nanoTime() - view.created() > 300_000_000_000L
                || !view.source().equals(checkout(root)) || !view.target().equals(checkout(other)))
            throw new IOException(t("미리보기가 만료되었거나 프로젝트가 바뀌었습니다. 다시 열어 주세요."));
        return view.source().head();
    }
}
