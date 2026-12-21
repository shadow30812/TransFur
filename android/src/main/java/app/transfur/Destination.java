package app.transfur;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.file.*;
import java.util.Objects;

final class Destination {
    static void copy(ContentResolver resolver,String treeAddress,Path verified) throws Exception {
        Uri tree=Uri.parse(treeAddress);
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        String name=Transfer.safe(verified.getFileName().toString());
        // Only write a newly created document. Never open a pre-existing path for replacement.
        Uri target=Objects.requireNonNull(DocumentsContract.createDocument(resolver,parent,"application/octet-stream",name));
        try(OutputStream out=Objects.requireNonNull(resolver.openOutputStream(target,"w"))) {
            Files.copy(verified,out);
        }
        try(InputStream in=Objects.requireNonNull(resolver.openInputStream(target))) {
            byte[] buffer=new byte[65536];
            var hash=Transfer.sha();
            long total=0;
            for(int n;(n=in.read(buffer))!=-1;) {
                hash.update(buffer,0,n);
                total+=n;
            }
            if(!Transfer.matches(verified,total,hash.digest(),buffer)) throw new IOException("Destination verification failed");
        }
    }
}
