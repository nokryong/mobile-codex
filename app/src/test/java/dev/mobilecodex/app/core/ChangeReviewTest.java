package dev.mobilecodex.app.core;
import org.json.JSONObject;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

/** Uses a real temporary Git repository; no developer repository or index is touched. */
public class ChangeReviewTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static String readText(java.nio.file.Path path)throws IOException{return new String(Files.readAllBytes(path),java.nio.charset.StandardCharsets.UTF_8);}
    private static void writeText(java.nio.file.Path path,String text)throws IOException{Files.write(path,text.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    private File root; private ChangeReview changes;
    private byte[] git(File directory, List<String> args) throws Exception {
        ArrayList<String> argv = new ArrayList<>(List.of("git", "--literal-pathspecs")); argv.addAll(args);
        return ProcessOutput.run(new ProcessBuilder(argv).directory(directory), 16*1024*1024, 10);
    }
    private String git(String... args) throws Exception { return new String(git(root, Arrays.asList(args)), StandardCharsets.UTF_8).trim(); }
    private void write(String path,String text) throws Exception { Path p=root.toPath().resolve(path); Files.createDirectories(p.getParent()); writeText(p,text); }
    @Before public void setup() throws Exception {
        root=temp.newFolder("project"); changes=new ChangeReview(temp.newFolder("backups"), this::git);
        git("init"); git("config","user.email","test@example.invalid"); git("config","user.name","Test");
        write("한 글[1].txt","original\n"); git("add","."); git("commit","-m","baseline");
    }
    @Test public void restoresOnlySelectedWorktreeFileAndCanUndoRestoreWithoutChangingIndex() throws Exception {
        write("한 글[1].txt","staged\n"); git("add","."); write("한 글[1].txt","working\n"); write("other.txt","keep");
        String index=git("write-tree"); JSONObject preview=changes.preview(root,"한 글[1].txt");
        assertEquals("original\n",preview.getString("before")); assertEquals("working\n",preview.getString("after"));
        JSONObject result=changes.restore(root,preview.getString("token"));
        assertEquals("original\n",readText(root.toPath().resolve("한 글[1].txt"))); assertEquals(index,git("write-tree"));
        assertEquals("keep",readText(root.toPath().resolve("other.txt")));
        JSONObject backup=changes.previewBackup(root,result.getString("backupId")); changes.restore(root,backup.getString("token"));
        assertEquals("working\n",readText(root.toPath().resolve("한 글[1].txt"))); assertEquals(index,git("write-tree"));
    }
    @Test public void refusesChangedFilesHeadAndCrossProjectTokens() throws Exception {
        write("한 글[1].txt","edit"); JSONObject p=changes.preview(root,"한 글[1].txt"); write("한 글[1].txt","external");
        assertThrows(IOException.class,()->changes.restore(root,p.getString("token"))); assertEquals("external",readText(root.toPath().resolve("한 글[1].txt")));
        JSONObject q=changes.preview(root,"한 글[1].txt"); git("add","."); git("commit","-m","moved head");
        assertThrows(IOException.class,()->changes.restore(root,q.getString("token")));
        assertThrows(IOException.class,()->changes.restore(temp.newFolder("other"),q.getString("token")));
    }
    @Test public void newFileRemovalHasRecoverableCopyAndRejectsLaterEditsToRestoreResult() throws Exception {
        write("new.txt","new content"); JSONObject p=changes.preview(root,"new.txt"); assertFalse(p.getBoolean("beforeExists"));
        JSONObject restored=changes.restore(root,p.getString("token")); assertFalse(new File(root,"new.txt").exists());
        JSONObject backup=changes.previewBackup(root,restored.getString("backupId")); changes.restore(root,backup.getString("token"));
        assertEquals("new content",readText(root.toPath().resolve("new.txt")));
        assertThrows(IOException.class,()->changes.previewBackup(root,restored.getString("backupId")));
    }
    @Test public void subdirectoryReviewDoesNotIncludeOrRestoreSiblingFiles() throws Exception {
        write("sub/a.txt","old"); write("sibling.txt","sibling"); git("add","."); git("commit","-m","folders");
        write("sub/a.txt","new"); write("sibling.txt","untouched edit"); File sub=new File(root,"sub");
        JSONObject list=changes.list(sub); assertEquals(1,list.getJSONArray("entries").length());
        JSONObject p=changes.preview(sub,"a.txt"); assertEquals("old",p.getString("before")); changes.restore(sub,p.getString("token"));
        assertEquals("untouched edit",readText(root.toPath().resolve("sibling.txt")));
    }
    @Test public void rejectsTraversalGitInternalsAndSymlinks() throws Exception {
        assertThrows(IOException.class,()->changes.preview(root,"../outside")); assertThrows(IOException.class,()->changes.preview(root,".git/config"));
        Path outside=temp.newFile("outside").toPath(); writeText(outside,"preserve"); Files.createSymbolicLink(new File(root,"link").toPath(),outside);
        assertThrows(IOException.class,()->changes.preview(root,"link")); assertEquals("preserve",readText(outside));
    }
    @Test public void emptyRepositoryAndDeletedFilesCanBeReviewed() throws Exception {
        File empty=temp.newFolder("empty"); git(empty,List.of("init")); writeText(new File(empty,"first.txt").toPath(),"first");
        assertFalse(changes.preview(empty,"first.txt").getBoolean("beforeExists"));
        Files.delete(root.toPath().resolve("한 글[1].txt")); JSONObject p=changes.preview(root,"한 글[1].txt"); assertFalse(p.getBoolean("afterExists")); changes.restore(root,p.getString("token"));
        assertEquals("original\n",readText(root.toPath().resolve("한 글[1].txt")));
    }
    @Test public void partialStageUnstageAndRevertLeaveOtherHunksIntact() throws Exception {
        String path="multi.txt";
        StringBuilder base=new StringBuilder();for(int i=1;i<=40;i++)base.append("line ").append(i).append('\n');
        String initial=base.toString();write(path,initial);git("add","--",path);git("commit","-m","multi");
        String modified=initial.replace("line 2\n","first edit\n").replace("line 35\n","second edit\n");
        write(path,modified);
        JSONObject hunks=changes.hunks(root,path,"unstaged");
        assertEquals(2,hunks.getJSONArray("hunks").length());
        String first=hunks.getJSONArray("hunks").getJSONObject(0).getString("token");
        String stale=hunks.getJSONArray("hunks").getJSONObject(1).getString("token");
        changes.applyHunk(root,first,"stage");
        assertEquals(initial.replace("line 2\n","first edit\n").trim(),git("show",":"+path));
        assertEquals(modified,readText(root.toPath().resolve(path)));
        assertThrows(IOException.class,()->changes.applyHunk(root,stale,"stage"));
        JSONObject staged=changes.hunks(root,path,"staged");
        changes.applyHunk(root,staged.getJSONArray("hunks").getJSONObject(0).getString("token"),"unstage");
        assertEquals(initial.trim(),git("show",":"+path));
        JSONObject next=changes.hunks(root,path,"unstaged");
        JSONObject row=next.getJSONArray("hunks").getJSONObject(1);assertTrue(row.getBoolean("canRevert"));
        JSONObject restored=changes.applyHunk(root,row.getString("token"),"revert");
        assertEquals(initial.replace("line 2\n","first edit\n"),readText(root.toPath().resolve(path)));
        assertEquals(initial.trim(),git("show",":"+path));
        JSONObject backup=changes.previewBackup(root,restored.getString("backupId"));
        changes.restore(root,backup.getString("token"));assertEquals(modified,readText(root.toPath().resolve(path)));
    }
    @Test public void hunkRevertRejectsFileChangesAndUnsupportedFiles() throws Exception {
        write("한 글[1].txt","edit\n");
        JSONObject preview=changes.hunks(root,"한 글[1].txt","unstaged");
        String token=preview.getJSONArray("hunks").getJSONObject(0).getString("token");
        write("한 글[1].txt","external\n");
        assertThrows(IOException.class,()->changes.applyHunk(root,token,"revert"));
        assertEquals("external\n",readText(root.toPath().resolve("한 글[1].txt")));
        write("new.txt","new file\n");
        assertEquals(0,changes.hunks(root,"new.txt","unstaged").getJSONArray("hunks").length());
        assertThrows(IOException.class,()->changes.hunks(root,"../outside","unstaged"));
    }
    @Test public void worktreeUsesNewBranchAndDoesNotCopyDirtySourceOrOverwriteDestination() throws Exception {
        String originalBranch=git("symbolic-ref","--short","HEAD");
        String head=git("rev-parse","HEAD");
        write("한 글[1].txt","dirty source\n");
        File destination=temp.newFolder("worktree");
        JSONObject made=ProjectWorktrees.create(root,destination,this::git);
        assertEquals(head,made.getString("head"));
        assertEquals("original\n",readText(destination.toPath().resolve("한 글[1].txt")));
        assertEquals("dirty source\n",readText(root.toPath().resolve("한 글[1].txt")));
        assertEquals(originalBranch,git("symbolic-ref","--short","HEAD"));
        assertEquals(made.getString("branch"),new String(git(destination,List.of("symbolic-ref","--short","HEAD")),StandardCharsets.UTF_8).trim());
        File occupied=temp.newFolder("occupied");writeText(occupied.toPath().resolve("keep.txt"),"keep");
        assertThrows(IOException.class,()->ProjectWorktrees.create(root,occupied,this::git));
        assertEquals("keep",readText(occupied.toPath().resolve("keep.txt")));
        File nested=new File(root,"nested");assertTrue(nested.mkdir());
        assertThrows(IOException.class,()->ProjectWorktrees.create(root,nested,this::git));
    }
    @Test public void worktreeReviewIncludesNewFilesAndOverlappingLocalEditsButNoRestoreCapability() throws Exception {
        File target = temp.newFolder("linked checkout");
        ProjectWorktrees.create(root, target, this::git);
        String path = "한 글[1].txt";
        write(path, "do not overwrite\n");
        writeText(target.toPath().resolve(path), "proposal\n");
        writeText(target.toPath().resolve("new file.md"), "extra\n");
        git(target, List.of("add", "--", path));
        String sourceIndex = git("write-tree");
        byte[] targetIndex = git(target, List.of("write-tree"));
        JSONObject list = changes.listWorktree(root, target);
        assertEquals(git("rev-parse","HEAD"), list.getString("base"));
        assertEquals(2, list.getJSONArray("entries").length());
        assertEquals(path, list.getJSONArray("entries").getJSONObject(0).getString("path"));
        assertTrue(list.getJSONArray("entries").getJSONObject(0).getBoolean("overlap"));
        assertFalse(list.getJSONArray("entries").getJSONObject(1).getBoolean("overlap"));
        String id = list.getString("reviewId");
        JSONObject preview = changes.previewWorktree(root, target, id, path);
        assertEquals("original\n", preview.getString("before"));
        assertEquals("proposal\n", preview.getString("after"));
        assertFalse(preview.getBoolean("canRestore"));
        assertFalse(preview.has("token"));
        assertFalse(changes.previewWorktree(root,target,id,"new file.md").getBoolean("beforeExists"));
        assertThrows(IOException.class, () -> changes.restore(root, id));
        assertThrows(IOException.class, () -> changes.previewWorktree(root, target, id, ".git/config"));
        assertThrows(IOException.class, () -> changes.previewWorktree(target, root, id, path));
        assertEquals(sourceIndex, git("write-tree"));
        assertArrayEquals(targetIndex, git(target, List.of("write-tree")));
        assertEquals("do not overwrite\n", readText(root.toPath().resolve(path)));
        assertEquals("proposal\n", readText(target.toPath().resolve(path)));
    }
    @Test public void worktreeReviewRejectsSiblingRepositoriesChangedHeadsLinksAndUnlistedPaths() throws Exception {
        File unrelated = temp.newFolder("other");
        git(unrelated, List.of("init"));
        git(unrelated, List.of("-c","user.name=Test","-c","user.email=test@example.invalid","commit","--allow-empty","-m","other"));
        assertThrows(IOException.class, () -> changes.listWorktree(root, unrelated));
        assertThrows(IOException.class, () -> changes.listWorktree(root, root));
        File linked = temp.newFolder("linked");
        ProjectWorktrees.create(root, linked, this::git);
        String path = "한 글[1].txt";
        Files.delete(linked.toPath().resolve(path));
        String id = changes.listWorktree(root, linked).getString("reviewId");
        assertFalse(changes.previewWorktree(root, linked, id, path).getBoolean("afterExists"));
        assertThrows(IOException.class, () -> changes.previewWorktree(root, linked, id, "../other"));
        Files.createSymbolicLink(linked.toPath().resolve(path), root.toPath().resolve(path));
        assertThrows(IOException.class, () -> changes.previewWorktree(root, linked, id, path));
        Files.delete(linked.toPath().resolve(path));
        git(linked, List.of("commit", "--allow-empty", "-m", "moved"));
        assertThrows(IOException.class, () -> changes.previewWorktree(root, linked, id, path));
        String next = changes.listWorktree(root, linked).getString("reviewId");
        git("commit","--allow-empty","-m","new baseline");
        assertThrows(IOException.class, () -> changes.previewWorktree(root, linked, next, path));
    }
    @Test public void ordinaryTextBeginningWithABinaryOrSizeLabelStillRendersAsText() throws Exception {
        write("labels.txt","[바이너리 파일 · 15 bytes]\nThis is a text document.");
        assertFalse(changes.preview(root,"labels.txt").getBoolean("previewLimited"));
    }
    @Test public void localLinkResolutionStaysInsideGrantedRootAndNeverLaunches() throws Exception {
        assertEquals("한 글[1].txt",LocalFileLink.relative(new File(root,"한 글[1].txt").getPath(),root));
        assertEquals("src/file.js",LocalFileLink.relative("./src/file.js",root));
        assertThrows(Exception.class,()->LocalFileLink.relative("../secret.txt",root));
        assertThrows(IOException.class,()->LocalFileLink.relative(new File(temp.getRoot(),"outside.txt").getPath(),root));
        assertThrows(IOException.class,()->LocalFileLink.relative(".git/config",root));
        assertThrows(IOException.class,()->LocalFileLink.relative("file://host/a.txt",root));
        Path outside=temp.newFile("secret").toPath();
        Files.createSymbolicLink(root.toPath().resolve("link.txt"),outside);
        assertThrows(IOException.class,()->LocalFileLink.relative("link.txt",root));
        assertTrue(LocalFileLink.viewable("src/main.py"));
        assertTrue(LocalFileLink.viewable("image.webp"));
        assertFalse(LocalFileLink.viewable("install.apk"));
        assertFalse(LocalFileLink.viewable("program.exe"));
    }

}
