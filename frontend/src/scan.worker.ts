import init, { Compiler } from "@virustotal/yara-x";

// Run in a dedicated worker. Never send file contents to a third-party service.
const rules = String.raw`
rule Antivirus_test_marker {
  strings:
    $a = "EICAR-STANDARD-ANTIVIRUS-TEST-FILE"
  condition: $a
}
rule Active_PDF {
  strings:
    $pdf = "%PDF-"
    $a = "/JavaScript" nocase
    $b = "/JS" fullword
    $c = "/Launch" nocase
    $d = "/EmbeddedFile" nocase
    $e = "/RichMedia" nocase
    $f = "/XFA" nocase
  condition: $pdf and any of ($a,$b,$c,$d,$e,$f)
}
rule Embedded_executable_or_script {
  strings:
    $dos = "This program cannot be run in DOS mode"
    $exe = { 50 45 00 00 ( 4C 01 | 64 86 | 64 AA ) }
    $script = "<script" nocase
    $shell = "WScript.Shell" ascii wide nocase
    $ps = "powershell.exe" ascii wide nocase
    $hta = "mshta.exe" ascii wide nocase
    $archive = { 50 4B 03 04 }
    $central = { 50 4B 05 06 }
  condition: ($dos and $exe) or $script or $shell or $ps or $hta or ($archive and $central)
}
`;

self.onmessage = async ({ data }: { data: Uint8Array }) => {
  try {
    await init();
    const compiler = new Compiler();
    compiler.addSource(rules);
    const compiled = compiler.build();
    const scanner = compiled.scanner();
    const result = scanner.scan(data);
    if (!result.valid || !Array.isArray(result.matches))
      throw Error("Invalid scan");
    self.postMessage(result.matches.length ? "blocked" : "clean");
  } catch {
    self.postMessage("failed");
  }
};
