package com.fixture.compat;

public final class MainActivity extends android.app.Activity {
    @Override public void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        if (!getPackageName().equals("com.fixture.compat")) throw new IllegalStateException("Package reference mismatch");
        String type = getContentResolver().getType(android.net.Uri.parse("content://com.sdk.fixed/items"));
        if (!"compat/ok".equals(type)) throw new IllegalStateException("Provider reference mismatch");
        try { Class.forName("com.fixture.compat.MainActivity"); }
        catch (ClassNotFoundException e) { throw new IllegalStateException("Class names must be preserved", e); }
        android.widget.TextView text = new android.widget.TextView(this);
        text.setText("Compatibilidad verificada");
        setContentView(text);
    }
    public static final class ProbeProvider extends android.content.ContentProvider {
        @Override public boolean onCreate() { return true; }
        @Override public String getType(android.net.Uri uri) { return "compat/ok"; }
        @Override public android.database.Cursor query(android.net.Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
        @Override public android.net.Uri insert(android.net.Uri uri, android.content.ContentValues values) { return null; }
        @Override public int delete(android.net.Uri uri, String selection, String[] args) { return 0; }
        @Override public int update(android.net.Uri uri, android.content.ContentValues values, String selection, String[] args) { return 0; }
    }
}
