param(
    [Parameter(Mandatory)][string]$Exe,
    [Parameter(Mandatory)][string]$Icon
)
# Replaces the application icon embedded in a Windows executable with the images in an
# .ico file. The existing RT_GROUP_ICON resource names/languages are reused, and the old
# RT_ICON images are removed, so Explorer, shortcuts and the taskbar show the new icon.
# Uses only Win32 resource-update APIs; no third-party tools. The executable must be unsigned.
$ErrorActionPreference = 'Stop'
$Exe = (Resolve-Path -LiteralPath $Exe).Path
$Icon = (Resolve-Path -LiteralPath $Icon).Path

Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;

public static class ExeIconWriter {
    const int RT_ICON = 3, RT_GROUP_ICON = 14;
    const uint LOAD_LIBRARY_AS_DATAFILE = 0x2;
    delegate bool EnumNames(IntPtr h, IntPtr type, IntPtr name, IntPtr p);
    delegate bool EnumLangs(IntPtr h, IntPtr type, IntPtr name, ushort lang, IntPtr p);
    [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Unicode)] static extern IntPtr LoadLibraryExW(string f, IntPtr h, uint flags);
    [DllImport("kernel32", SetLastError = true)] static extern bool FreeLibrary(IntPtr h);
    [DllImport("kernel32", SetLastError = true)] static extern bool EnumResourceNamesW(IntPtr h, IntPtr type, EnumNames cb, IntPtr p);
    [DllImport("kernel32", SetLastError = true)] static extern bool EnumResourceLanguagesW(IntPtr h, IntPtr type, IntPtr name, EnumLangs cb, IntPtr p);
    [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Unicode)] static extern IntPtr BeginUpdateResourceW(string f, bool del);
    [DllImport("kernel32", SetLastError = true)] static extern bool UpdateResourceW(IntPtr h, IntPtr type, IntPtr name, ushort lang, byte[] data, uint size);
    [DllImport("kernel32", SetLastError = true)] static extern bool EndUpdateResourceW(IntPtr h, bool discard);

    class Res { public IntPtr Name; public ushort Lang; }

    static IntPtr CopyName(IntPtr n) {
        return ((ulong)n >> 16) == 0 ? n : Marshal.StringToHGlobalUni(Marshal.PtrToStringUni(n));
    }

    static List<Res> Enumerate(string exe, int type) {
        var list = new List<Res>();
        IntPtr m = LoadLibraryExW(exe, IntPtr.Zero, LOAD_LIBRARY_AS_DATAFILE);
        if (m == IntPtr.Zero) throw new Win32Exception();
        try {
            EnumResourceNamesW(m, (IntPtr)type, (h, t, name, p) => {
                IntPtr copy = CopyName(name);
                EnumResourceLanguagesW(h, t, name, (h2, t2, n2, lang, p2) => { list.Add(new Res { Name = copy, Lang = lang }); return true; }, IntPtr.Zero);
                return true;
            }, IntPtr.Zero);
        } finally { FreeLibrary(m); }
        return list;
    }

    public static string Describe(string exe) {
        var sb = new System.Text.StringBuilder();
        foreach (var r in Enumerate(exe, RT_GROUP_ICON)) sb.AppendLine("group " + Name(r.Name) + " lang " + r.Lang);
        foreach (var r in Enumerate(exe, RT_ICON)) sb.AppendLine("icon  " + Name(r.Name) + " lang " + r.Lang);
        return sb.ToString();
    }
    static string Name(IntPtr n) { return ((ulong)n >> 16) == 0 ? "#" + (long)n : Marshal.PtrToStringUni(n); }

    public static void Replace(string exe, string icoPath) {
        byte[] ico = File.ReadAllBytes(icoPath);
        if (ico.Length < 6 || BitConverter.ToUInt16(ico, 0) != 0 || BitConverter.ToUInt16(ico, 2) != 1) throw new InvalidDataException("Not an .ico file");
        int count = BitConverter.ToUInt16(ico, 4);
        if (count < 1) throw new InvalidDataException("Empty .ico file");
        var groups = Enumerate(exe, RT_GROUP_ICON);
        var icons = Enumerate(exe, RT_ICON);
        if (groups.Count == 0) throw new InvalidOperationException("Executable has no icon group to replace");
        var grp = new MemoryStream();
        var w = new BinaryWriter(grp);
        w.Write((ushort)0); w.Write((ushort)1); w.Write((ushort)count);
        var images = new List<byte[]>();
        for (int i = 0; i < count; i++) {
            int e = 6 + i * 16;
            uint size = BitConverter.ToUInt32(ico, e + 8), off = BitConverter.ToUInt32(ico, e + 12);
            var img = new byte[size]; Array.Copy(ico, off, img, 0, size); images.Add(img);
            w.Write(ico, e, 8);                 // width, height, colors, reserved, planes, bitcount
            w.Write(size); w.Write((ushort)(i + 1));
        }
        byte[] groupData = grp.ToArray();
        IntPtr h = BeginUpdateResourceW(exe, false);
        if (h == IntPtr.Zero) throw new Win32Exception();
        bool ok = false;
        try {
            foreach (var r in icons) Check(UpdateResourceW(h, (IntPtr)RT_ICON, r.Name, r.Lang, null, 0));
            foreach (var r in groups) Check(UpdateResourceW(h, (IntPtr)RT_GROUP_ICON, r.Name, r.Lang, null, 0));
            ushort lang = groups[0].Lang;
            for (int i = 0; i < count; i++) Check(UpdateResourceW(h, (IntPtr)RT_ICON, (IntPtr)(i + 1), lang, images[i], (uint)images[i].Length));
            foreach (var r in groups) Check(UpdateResourceW(h, (IntPtr)RT_GROUP_ICON, r.Name, lang, groupData, (uint)groupData.Length));
            ok = true;
        } finally {
            if (!EndUpdateResourceW(h, !ok) && ok) throw new Win32Exception();
        }
    }
    static void Check(bool r) { if (!r) throw new Win32Exception(); }
}
'@

[ExeIconWriter]::Replace($Exe, $Icon)
Write-Output ([ExeIconWriter]::Describe($Exe))
