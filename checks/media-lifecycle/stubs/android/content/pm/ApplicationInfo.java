package android.content.pm; public record ApplicationInfo(String name){public CharSequence loadLabel(PackageManager pm){return name;}}
