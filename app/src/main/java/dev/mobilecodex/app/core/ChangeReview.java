package dev.mobilecodex.app.core;

import static dev.mobilecodex.app.core.Texts.t;
import org.json.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import static dev.mobilecodex.app.core.Json.*;

/** Local file and hunk previews. Full-file restores keep the index; explicit hunk stage/unstage changes only the index. */
public final class ChangeReview {
    public interface Runner { byte[] run(File directory, List<String> args) throws Exception; }
    private static final int LIMIT = 8 * 1024 * 1024;
    private final File backups;
    private final Runner runner;
    private final WorktreeReview worktrees;
    private final LinkedHashMap<String, Preview> previews = new LinkedHashMap<>();
    private record Preview(File root, String path, byte[] expected, byte[] replacement, String head, String label, long time) {}
    public ChangeReview(File backups, Runner runner) {
        this.backups = backups;
        this.runner = runner;
        worktrees = new WorktreeReview(runner);
    }
    private byte[] git(File root, String... args) throws Exception { return runner.run(root, Arrays.asList(args)); }
    private String head(File root) throws Exception {
        git(root, "rev-parse", "--is-inside-work-tree");
        try { return new String(git(root, "rev-parse", "--verify", "HEAD"), StandardCharsets.UTF_8).trim(); }
        catch (Exception unborn) { return ""; }
    }
    public JSONObject list(File root) throws Exception {
        String status = new String(git(root, "-c", "status.relativePaths=true", "status", "--porcelain=v1", "-z", "--untracked-files=all", "--no-renames", "--", "."), StandardCharsets.UTF_8);
        JSONArray entries = new JSONArray();
        for (String item : status.split("\u0000")) {
            if (item.length() < 4) continue;
            String path = item.substring(3);
            entries.put(obj("path", path, "status", item.substring(0, 2)));
        }
        return obj("entries", entries, "note", t("Git HEAD와 현재 작업 파일을 비교합니다. 직접 수정한 내용도 포함합니다. 복원은 파일 내용만 바꾸며 스테이징은 유지합니다."));
    }
    public JSONObject preview(File root, String path) throws Exception {
        Path target = safe(root, path); byte[] current = read(target);
        String head = head(root);
        return remember(root, path, current, committed(root, head, path), head, t("HEAD 내용으로 복원"));
    }
    private byte[] committed(File root, String head, String path) throws Exception {
        if (!head.isEmpty()) {
            String tree = new String(git(root, "ls-tree", "-z", head, "--", path), StandardCharsets.UTF_8);
            if (!tree.isEmpty()) {
                String[] fields = tree.substring(0, tree.indexOf('\t')).split(" ");
                if (!fields[0].equals("100644") && !fields[0].equals("100755")) throw new IOException(t("일반 파일만 복원할 수 있습니다. 링크·하위 저장소는 터미널에서 확인해 주세요."));
                return git(root, "cat-file", "blob", fields[2]);
            }
        }
        return null;
    }
    public JSONObject listWorktree(File root, File target) throws Exception {
        return worktrees.list(root, target);
    }
    public JSONObject previewWorktree(File root, File target, String reviewId, String path) throws Exception {
        String base = worktrees.verifiedBase(root, target, reviewId, path);
        byte[] after = read(safe(target, path));
        byte[] before = committed(root, base, path);
        // No restore token is created, including for a file that is new or deleted in the other checkout.
        return comparison(path, after, before).put("canRestore", false)
            .put("note", t("원본의 HEAD와 선택한 Worktree의 현재 파일을 비교합니다. 파일과 스테이징은 그대로 유지됩니다."));
    }
    // Git supplies every patch byte. UI receives only an opaque token and text.
    // Unlike the HEAD comparison, these hunks are relative to the index (or HEAD).
    private record HunkPreview(File root,String path,String kind,String head,String digest,String patch,String body,long time) {}
    private final LinkedHashMap<String,HunkPreview> hunkPreviews=new LinkedHashMap<>();
    private static final java.util.regex.Pattern HUNK=java.util.regex.Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*$");
    private static final int MAX_PATCH=1024*1024,MAX_HUNKS=80;
    private File hunkRoot(File root)throws Exception{
        File canonical=root.getCanonicalFile();
        String top=new String(git(canonical,"-c","core.fsmonitor=false","rev-parse","--show-toplevel"),StandardCharsets.UTF_8).replaceFirst("\\r?\\n$","");
        if(!canonical.equals(new File(top).getCanonicalFile()))
            throw new IOException(t("Git 저장소의 최상위 폴더를 선택해 주세요."));
        return canonical;
    }
    private byte[] hunkDiff(File root,String path,String kind)throws Exception{
        safe(root,path);
        if(!Set.of("staged","unstaged").contains(kind))throw new IOException(t("잘못된 Git 변경 구분입니다."));
        List<String> args=new ArrayList<>(List.of("-c","core.fsmonitor=false","-c","core.hooksPath=/dev/null","diff","--no-ext-diff","--no-textconv","--no-renames","--no-color","--full-index","--unified=3","--src-prefix=a/","--dst-prefix=b/","--output-indicator-new=+","--output-indicator-old=-","--output-indicator-context= "));
        if(kind.equals("staged"))args.add("--cached");
        args.add("--");args.add(path);
        byte[] result=runner.run(root,args);
        if(result.length>MAX_PATCH)throw new IOException(t("변경 구간이 너무 큽니다. 터미널에서 검토해 주세요."));
        return result;
    }
    private static String strictText(byte[] bytes)throws CharacterCodingException{
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }
    public JSONObject hunks(File root,String path,String kind)throws Exception{
        root=hunkRoot(root);Path target=safe(root,path);
        String revision=head(root);if(revision.isBlank())throw new IOException(t("첫 커밋이 있는 Git 프로젝트에서 변경 구간을 사용할 수 있습니다."));
        byte[] raw=hunkDiff(root,path,kind);
        // One current native preview set: bound cached patch memory and
        // invalidate tokens whenever the user requests a different diff.
        hunkPreviews.clear();
        String digest=hash(raw);
        JSONArray rows=new JSONArray();
        if(raw.length==0)return obj("path",path,"kind",kind,"hunks",rows);
        String diff=strictText(raw);String[] lines=diff.split("\n",-1);
        int first=-1;
        for(int i=0;i<lines.length;i++)if(HUNK.matcher(lines[i]).matches()){first=i;break;}
        // Only ordinary tracked text modifications. Never apply mode changes,
        // rename/copy, binary, symlink, new/deleted-file or multi-file patches.
        if(first!=4||!lines[0].startsWith("diff --git ")||
            !lines[1].matches("index [0-9a-f]+\\.\\.[0-9a-f]+ 100(?:644|755)")||
            !lines[2].startsWith("--- ")||!lines[3].startsWith("+++ ")||
            lines[2].equals("--- /dev/null")||lines[3].equals("+++ /dev/null"))
            return obj("path",path,"kind",kind,"hunks",rows,"note",t("일반 텍스트 파일의 수정 구간만 지원합니다."));
        String prefix=String.join("\n",Arrays.copyOfRange(lines,0,first))+"\n";
        List<String> bodies=new ArrayList<>();
        StringBuilder current=null;
        for(int i=first;i<lines.length-1;i++){
            String line=lines[i];
            if(HUNK.matcher(line).matches()){
                if(current!=null)bodies.add(current.toString());
                current=new StringBuilder();
            }else if(current==null||line.isEmpty()||" +-".indexOf(line.charAt(0))<0&&!line.equals("\\ No newline at end of file"))
                throw new IOException(t("Git 변경 구간의 형식을 확인할 수 없습니다."));
            current.append(line).append('\n');
        }
        if(current!=null)bodies.add(current.toString());
        if(bodies.size()>MAX_HUNKS)throw new IOException(t("변경 구간이 너무 많습니다. 터미널에서 검토해 주세요."));
        byte[] working=kind.equals("unstaged")?read(target):null;
        for(String body:bodies){
            String token=UUID.randomUUID().toString();
            hunkPreviews.put(token,new HunkPreview(root,path,kind,revision,digest,prefix+body,body,System.currentTimeMillis()));
            boolean canRevert=false;
            if(working!=null&&working.length<=MAX_PATCH)try{reverseTextHunk(working,body);canRevert=true;}catch(Exception ignored){}
            rows.put(obj("token",token,"text",body,"canRevert",canRevert));
        }
        return obj("path",path,"kind",kind,"hunks",rows);
    }
    /** Apply the reverse of one exact LF/UTF-8 hunk to the original bytes.
     * Use the existing durable backup + compare-and-replace path for discards.
     * No fuzzy matching, newline normalization or binary writes. */
    static byte[] reverseTextHunk(byte[] bytes,String body)throws Exception{
        if(bytes==null||bytes.length>LIMIT)throw new IOException("Unsupported hunk");
        String text=strictText(bytes);
        if(text.indexOf('\r')>=0||text.indexOf('\0')>=0||(!text.isEmpty()&&!text.endsWith("\n"))||body.contains("\\ No newline at end of file"))
            throw new IOException("Unsupported hunk newline format");
        String[] parts=body.split("\n",-1);
        java.util.regex.Matcher header=HUNK.matcher(parts[0]);
        if(!header.matches())throw new IOException("Invalid hunk");
        int oldCount=header.group(2)==null?1:Integer.parseInt(header.group(2));
        int newStart=Integer.parseInt(header.group(3)),newCount=header.group(4)==null?1:Integer.parseInt(header.group(4));
        List<String> lines=new ArrayList<>();
        if(!text.isEmpty())lines.addAll(Arrays.asList(text.substring(0,text.length()-1).split("\n",-1)));
        int at=newCount==0?newStart:newStart-1;
        if(at<0||at>lines.size()||newCount>lines.size()-at)throw new IOException("Stale hunk");
        List<String> oldLines=new ArrayList<>(),newLines=new ArrayList<>();
        for(int i=1;i<parts.length-1;i++){
            String line=parts[i];if(line.isEmpty())throw new IOException("Invalid hunk");
            char op=line.charAt(0);String content=line.substring(1);
            if(content.indexOf('\r')>=0||content.indexOf('\0')>=0)throw new IOException("Unsupported hunk");
            if(op==' '||op=='-')oldLines.add(content);
            if(op==' '||op=='+')newLines.add(content);
            if(op!=' '&&op!='-'&&op!='+')throw new IOException("Invalid hunk");
        }
        if(oldLines.size()!=oldCount||newLines.size()!=newCount||!lines.subList(at,at+newCount).equals(newLines))
            throw new IOException("Stale hunk");
        lines.subList(at,at+newCount).clear();lines.addAll(at,oldLines);
        return (lines.isEmpty()?"":String.join("\n",lines)+"\n").getBytes(StandardCharsets.UTF_8);
    }
    public JSONObject applyHunk(File root,String token,String action)throws Exception{
        HunkPreview h=hunkPreviews.get(token);
        root=hunkRoot(root);
        if(h==null||!h.root.equals(root)||System.currentTimeMillis()-h.time>300000)
            throw new IOException(t("미리보기가 만료되었거나 프로젝트가 바뀌었습니다. 다시 열어 주세요."));
        if(!h.head.equals(head(root))||!h.digest.equals(hash(hunkDiff(root,h.path,h.kind))))
            throw new IOException(t("미리보기 이후 Git 변경 사항이 바뀌었습니다. 다시 열어 주세요."));
        if(action.equals("revert")&&h.kind.equals("unstaged")){
            byte[] expected=read(safe(root,h.path));
            if(expected==null||expected.length>MAX_PATCH)throw new IOException(t("변경 구간이 너무 큽니다. 터미널에서 검토해 주세요."));
            byte[] replacement=reverseTextHunk(expected,h.body);
            JSONObject preview=remember(root,h.path,expected,replacement,h.head,t("선택한 변경 구간 되돌리기"));
            if(!h.digest.equals(hash(hunkDiff(root,h.path,h.kind))))throw new IOException(t("미리보기 이후 Git 변경 사항이 바뀌었습니다. 다시 열어 주세요."));
            JSONObject result=restore(root,preview.getString("token"));
            hunkPreviews.remove(token);
            return result;
        }
        if(!(action.equals("stage")&&h.kind.equals("unstaged")||action.equals("unstage")&&h.kind.equals("staged")))
            throw new IOException(t("잘못된 Git 변경 구분입니다."));
        Files.createDirectories(backups.toPath());
        Path patch=Files.createTempFile(backups.toPath(),"hunk-",".patch");
        try{
            Files.write(patch,h.patch.getBytes(StandardCharsets.UTF_8));
            List<String> args=new ArrayList<>(List.of("-c","core.hooksPath=/dev/null","-c","core.fsmonitor=false","apply","--cached","--whitespace=nowarn"));
            if(action.equals("unstage"))args.add("--reverse");
            List<String> check=new ArrayList<>(args);check.add("--check");check.add("--");check.add(patch.toString());
            runner.run(root,check);
            if(!h.head.equals(head(root))||!h.digest.equals(hash(hunkDiff(root,h.path,h.kind))))
                throw new IOException(t("미리보기 이후 Git 변경 사항이 바뀌었습니다. 다시 열어 주세요."));
            args.add("--");args.add(patch.toString());runner.run(root,args);
            hunkPreviews.remove(token);
            return obj("ok",true,"path",h.path,"action",action);
        }finally{Files.deleteIfExists(patch);}
    }
    private JSONObject remember(File root, String path, byte[] current, byte[] replacement, String head, String label) throws Exception {
        if ((current != null && current.length > LIMIT) || (replacement != null && replacement.length > LIMIT)) throw new IOException(t("8 MiB보다 큰 파일은 터미널에서 검토해 주세요."));
        String token = UUID.randomUUID().toString();
        while (previews.size() >= 8) previews.remove(previews.keySet().iterator().next());
        previews.put(token, new Preview(root.getCanonicalFile(), path, current, replacement, head, label, System.currentTimeMillis()));
        return comparison(path, current, replacement).put("token", token).put("actionLabel", label)
            .put("canRestore", !Arrays.equals(current, replacement))
            .put("note", t("현재 파일은 복원 전에 별도로 보관합니다. 다른 곳에서 파일이 바뀌면 복원을 중단합니다. Git 스테이징은 변경하지 않습니다."));
    }
    private static JSONObject comparison(String path, byte[] current, byte[] replacement) {
        DisplayText before = text(replacement), after = text(current);
        return obj("path", path, "before", before.value(), "after", after.value(), "beforeExists", replacement != null,
            "afterExists", current != null, "previewLimited", before.limited() || after.limited(),
            "beforeSha256", hash(replacement), "afterSha256", hash(current));
    }
    public JSONObject restore(File root, String token) throws Exception {
        Preview p = previews.get(token);
        if (p == null || !p.root.equals(root.getCanonicalFile()) || System.currentTimeMillis() - p.time > 300000) throw new IOException(t("미리보기가 만료되었거나 프로젝트가 바뀌었습니다. 다시 열어 주세요."));
        Path target = safe(root, p.path);
        if (p.head != null && !p.head.equals(head(root))) throw new IOException(t("Git HEAD가 변경되었습니다. 변경 사항을 다시 확인해 주세요."));
        if (!Arrays.equals(read(target), p.expected)) throw new IOException(t("미리보기 이후 파일이 변경되었습니다. 덮어쓰지 않았습니다."));
        if (Arrays.equals(p.expected, p.replacement)) throw new IOException(t("복원할 변경 사항이 없습니다."));
        Files.createDirectories(backups.toPath()); String id = UUID.randomUUID().toString();
        if (p.expected != null) Files.write(new File(backups, id + ".bin").toPath(), p.expected, StandardOpenOption.CREATE_NEW);
        JSONObject meta = obj("id", id, "root", p.root.getPath(), "path", p.path, "timestamp", System.currentTimeMillis(),
            "existed", p.expected != null, "sha256", hash(p.expected), "expectedAfter", hash(p.replacement), "completed", false);
        File metadata = new File(backups, id + ".json"); save(metadata, meta);
        // Recheck after backup I/O as another application can edit this file independently.
        if (!Arrays.equals(read(safe(root, p.path)), p.expected)) throw new IOException(t("백업 중 파일이 변경되었습니다. 덮어쓰지 않았습니다."));
        if (p.replacement == null) Files.delete(target);
        else {
            if (!Files.isDirectory(target.getParent())) throw new IOException(t("상위 폴더가 없습니다. 먼저 폴더를 복원해 주세요."));
            Path stage = Files.createTempFile(target.getParent(), ".mobile-codex-restore-", ".tmp");
            try {
                Files.write(stage, p.replacement);
                if (Files.exists(target)) {
                    try { Files.setPosixFilePermissions(stage, Files.getPosixFilePermissions(target)); } catch (UnsupportedOperationException ignored) {}
                }
                if (!Arrays.equals(read(safe(root, p.path)), p.expected)) throw new IOException(t("파일이 변경되었습니다. 다시 확인해 주세요."));
                Files.move(stage, target, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(stage); }
        }
        if (!Arrays.equals(read(target), p.replacement)) throw new IOException(t("복원 내용을 검증하지 못했습니다. 복원 사본을 확인해 주세요."));
        meta.put("completed", true); save(metadata, meta); previews.remove(token);
        return obj("ok", true, "path", p.path, "backupId", id);
    }
    public JSONArray history(File root) throws Exception {
        JSONArray entries = new JSONArray(); File[] files = backups.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) return entries;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        for (File file : files) {
            JSONObject item = parse(Utf8Files.read(file.toPath()));
            if (root.getCanonicalPath().equals(item.optString("root"))) { item.remove("root"); entries.put(item); }
        }
        return entries;
    }
    public JSONObject previewBackup(File root, String id) throws Exception {
        if (!id.matches("[a-f0-9-]{36}")) throw new IOException(t("잘못된 복원 기록입니다."));
        JSONObject item = parse(Utf8Files.read(new File(backups, id + ".json").toPath()));
        if (!root.getCanonicalPath().equals(item.optString("root"))) throw new IOException(t("다른 프로젝트의 복원 기록입니다."));
        String path = item.getString("path"); byte[] current = read(safe(root, path));
        if (!item.optBoolean("completed")) throw new IOException(t("완료되지 않은 복원입니다. 보관된 사본은 터미널에서 확인해 주세요: ") + new File(backups, id + ".bin"));
        if (!hash(current).equals(item.getString("expectedAfter"))) throw new IOException(t("복원 이후 파일이 다시 변경되었습니다. 자동으로 덮어쓰지 않습니다."));
        byte[] saved = item.getBoolean("existed") ? Files.readAllBytes(new File(backups, id + ".bin").toPath()) : null;
        if (!hash(saved).equals(item.getString("sha256"))) throw new IOException(t("복원 사본의 검증에 실패했습니다."));
        return remember(root, path, current, saved, null, t("복원 전 내용으로 되돌리기"));
    }
    private static void save(File file, JSONObject value) throws Exception { Utf8Files.write(file.toPath(), value.toString()); }
    private static String hash(byte[] data) { return data == null ? "missing" : WorkspacePath.hash(data); }
    private record DisplayText(String value, boolean limited) {}
    private static DisplayText text(byte[] bytes) {
        if (bytes == null) return new DisplayText("", false);
        if (bytes.length > 1024 * 1024) return new DisplayText(t("[큰 파일 · ") + bytes.length + " bytes]", true);
        try {
            String text = strictText(bytes);
            if (text.indexOf('\0') < 0) return new DisplayText(text, false);
        } catch (CharacterCodingException ignored) { }
        return new DisplayText(t("[바이너리 파일 · ") + bytes.length + " bytes]", true);
    }
    private static byte[] read(Path file) throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > LIMIT) throw new IOException(t("일반 파일(8 MiB 이하)만 미리보기에서 복원할 수 있습니다."));
        try (InputStream input = Files.newInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] block = new byte[8192]; int n;
            while ((n = input.read(block)) != -1) { if (out.size() + n > LIMIT) throw new IOException(t("파일 크기가 변경되었습니다.")); out.write(block, 0, n); }
            return out.toByteArray();
        }
    }
    private static Path safe(File root, String name) throws IOException {
        if (name.isEmpty() || name.startsWith("/") || name.indexOf('\0') >= 0) throw new IOException(t("잘못된 파일 경로입니다."));
        Path base = root.getCanonicalFile().toPath(), current = base;
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.equalsIgnoreCase(".git")) throw new IOException(t("작업 폴더 밖이나 Git 내부 파일은 복원할 수 없습니다."));
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) throw new IOException(t("링크를 따라 복원하지 않습니다."));
        }
        return current;
    }
}
