package dev.mobilecodex.app.core;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static dev.mobilecodex.app.core.Json.*;
import static dev.mobilecodex.app.core.Texts.t;

/** Git checkout confined to two explicit, already granted, disjoint project roots. */
public final class ProjectWorktrees {
    private ProjectWorktrees(){}
    private static byte[] git(ChangeReview.Runner runner,File root,String...args)throws Exception{
        List<String> command=new ArrayList<>(List.of("-c","core.hooksPath=/dev/null","-c","core.fsmonitor=false","-c","submodule.recurse=false"));
        command.addAll(Arrays.asList(args));return runner.run(root,command);
    }
    private static String value(byte[] bytes){return new String(bytes,StandardCharsets.UTF_8).replaceFirst("\\r?\\n$","");}
    public static JSONObject create(File root,File target,ChangeReview.Runner runner)throws Exception{
        root=root.getCanonicalFile();target=target.getCanonicalFile();
        Path source=root.toPath(),dest=target.toPath();
        if(!root.isDirectory()||!target.isDirectory()||source.startsWith(dest)||dest.startsWith(source))
            throw new IOException(t("Worktree 대상은 원본과 겹치지 않는 빈 폴더여야 합니다."));
        File[] children=target.listFiles();
        if(children==null||children.length!=0)throw new IOException(t("Worktree 대상은 원본과 겹치지 않는 빈 폴더여야 합니다."));
        File top=new File(value(git(runner,root,"rev-parse","--show-toplevel"))).getCanonicalFile();
        if(!top.equals(root))throw new IOException(t("Git 저장소의 최상위 폴더를 선택해 주세요."));
        String head=value(git(runner,root,"rev-parse","--verify","HEAD^{commit}"));
        if(!head.matches("[0-9a-f]{40}|[0-9a-f]{64}"))throw new IOException(t("첫 커밋이 있는 Git 프로젝트에서 Worktree를 만들 수 있습니다."));
        String branch="mobile-codex/"+UUID.randomUUID().toString().substring(0,12);
        // Recheck immediately before checkout. No --force and no automatic cleanup.
        children=target.listFiles();if(children==null||children.length!=0)throw new IOException(t("Worktree 대상은 원본과 겹치지 않는 빈 폴더여야 합니다."));
        git(runner,root,"worktree","add","-b",branch,"--",target.getPath(),head);
        String linked=value(git(runner,target,"rev-parse","--verify","HEAD"));
        String actualBranch=value(git(runner,target,"symbolic-ref","--short","HEAD"));
        if(!head.equals(linked)||!branch.equals(actualBranch))throw new IOException(t("Worktree를 검증하지 못했습니다. 대상 폴더를 확인해 주세요."));
        return obj("ok",true,"path",target.getPath(),"branch",branch,"head",head);
    }
}
