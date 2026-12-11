package com.astudillo.billing.document.adapter.http;

import com.astudillo.billing.document.application.DocumentSearch;
import com.astudillo.billing.shared.application.UseCaseFailure;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.*;

/** Versioned, canonical opaque cursor for (createdAt DESC, id DESC). No tenant or secret data. */
public final class DocumentCursor {
    private static final int SIZE=29;
    private DocumentCursor(){}
    public static String encode(DocumentSearch.Cursor cursor){
        if(cursor==null)return null;
        var bytes=ByteBuffer.allocate(SIZE).put((byte)1).putLong(cursor.createdAt().getEpochSecond())
                .putInt(cursor.createdAt().getNano()).putLong(cursor.id().getMostSignificantBits()).putLong(cursor.id().getLeastSignificantBits());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.array());
    }
    public static DocumentSearch.Cursor decode(String value){
        if(value==null)return null;
        try{
            if(!value.matches("[A-Za-z0-9_-]{39}"))throw new IllegalArgumentException();
            byte[] bytes=Base64.getUrlDecoder().decode(value);
            if(bytes.length!=SIZE)throw new IllegalArgumentException();
            var buffer=ByteBuffer.wrap(bytes);
            if(buffer.get()!=1)throw new IllegalArgumentException();
            long seconds=buffer.getLong();int nanos=buffer.getInt();
            if(nanos<0||nanos>=1_000_000_000||nanos%1000!=0)throw new IllegalArgumentException();
            var time=Instant.ofEpochSecond(seconds,nanos);
            // Bound to the application's four-digit fiscal time range.
            if(time.isBefore(Instant.parse("0001-01-01T00:00:00Z"))||!time.isBefore(Instant.parse("+10000-01-01T00:00:00Z")))
                throw new IllegalArgumentException();
            var cursor=new DocumentSearch.Cursor(time,new UUID(buffer.getLong(),buffer.getLong()));
            if(!encode(cursor).equals(value))throw new IllegalArgumentException();
            return cursor;
        }catch(RuntimeException malformed){
            throw new UseCaseFailure(UseCaseFailure.Kind.MALFORMED,"INVALID_CURSOR","The document cursor is malformed.");
        }
    }
}
