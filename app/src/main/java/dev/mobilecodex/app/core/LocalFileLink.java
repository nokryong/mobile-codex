package dev.mobilecodex.app.core;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static dev.mobilecodex.app.core.Texts.t;

/** Only maps a literal decoded file path to an already-granted workspace. */
public final class LocalFileLink {
    private LocalFileLink() {}
    private static final Set<String> TEXT=Set.of("txt","md","markdown","log","csv","tsv","json","jsonl","xml","yaml","yml","toml","ini","cfg","conf","properties","html","htm","css","scss","js","jsx","mjs","cjs","ts","tsx","py","java","kt","kts","c","h","cpp","hpp","rs","go","rb","php","swift","sql","sh","bash","zsh","ps1","bat","gradle","dart","vue","svelte","r","lua","tex","svg","diff","patch","gitignore","gitattributes");
    private static final Set<String> IMAGE=Set.of("png","jpg","jpeg","webp","gif","bmp","heic","heif","avif");
    public static String relative(String value,File root) throws IOException {
        if(value==null||value.isBlank()||value.length()>4096||value.chars().anyMatch(c->c<32)||value.indexOf('\\')>=0||value.startsWith("//"))
            throw new IOException(t("지원하지 않는 로컬 경로입니다."));
        if(value.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*"))throw new IOException(t("지원하지 않는 로컬 경로입니다."));
        String path=value;
        if(path.startsWith("/")){
            if(root==null)throw new IOException(t("선택한 폴더 안의 상대 경로만 사용할 수 있습니다."));
            String base=root.getCanonicalPath();
            if(path.equals(base))path="";
            else if(path.startsWith(base+File.separator))path=path.substring(base.length()+1);
            else throw new IOException(t("선택한 폴더 안의 상대 경로만 사용할 수 있습니다."));
        } else if(path.startsWith("./")) path=path.substring(2);
        for(String part:WorkspacePath.segments(path))if(part.equalsIgnoreCase(".git"))
            throw new IOException(t("Git 내부 파일은 직접 열 수 없습니다."));
        if(root!=null)checkDirect(root,path);
        return path;
    }
    public static void checkDirect(File root,String path)throws IOException{
        Path base=root.getCanonicalFile().toPath(),current=base;
        for(String part:WorkspacePath.segments(path)){
            current=current.resolve(part);
            if(Files.isSymbolicLink(current))throw new IOException(t("심볼릭 링크는 파일 화면에서 열 수 없습니다."));
        }
        if(!current.normalize().startsWith(base))throw new IOException(t("선택한 폴더 안의 상대 경로만 사용할 수 있습니다."));
    }
    public static boolean viewable(String path){
        String name=WorkspacePath.name(path).toLowerCase(Locale.ROOT);
        int dot=name.lastIndexOf('.');
        return (dot>=0 && IMAGE.contains(name.substring(dot+1))) || textViewable(path);
    }
    public static boolean textViewable(String path){
        String name=WorkspacePath.name(path).toLowerCase(Locale.ROOT);
        if(Set.of("makefile","dockerfile","license","readme","copying","notice","gemfile","rakefile","cmakelists.txt").contains(name))return true;
        int dot=name.lastIndexOf('.');
        if(dot<0)return false;
        String ext=name.substring(dot+1);
        return TEXT.contains(ext);
    }
}
