```
JMH version: 1.37
VM version: JDK 17.0.18, OpenJDK 64-Bit Server VM, 17.0.18+8
CPU: AMD Ryzen 5 3600 6-Core Processor
OS: Debian GNU/Linux 13 (trixie)
Args: -prof gc -f 2 -i 5
```

```
Benchmark                                                      Mode  Cnt      Score     Error   Units
EIP712Benchmark.domainSeparator                                avgt   10   2305.582 ±  36.146   ns/op
EIP712Benchmark.domainSeparator:gc.alloc.rate.norm             avgt   10    984.007 ±   0.001    B/op

EIP712Benchmark.hashStructFromStruct                           avgt   10   6861.625 ±  24.369   ns/op
EIP712Benchmark.hashStructFromStruct:gc.alloc.rate.norm        avgt   10   2640.020 ±   0.001    B/op

EIP712Benchmark.hashStructFromTypedData                        avgt   10  13289.239 ± 194.223   ns/op
EIP712Benchmark.hashStructFromTypedData:gc.alloc.rate.norm     avgt   10   9080.040 ±   0.001    B/op

EIP712Benchmark.signatureHashFromJson                          avgt   10  27265.424 ± 682.966   ns/op
EIP712Benchmark.signatureHashFromJson:gc.alloc.rate.norm       avgt   10  34712.081 ±  12.747    B/op

EIP712Benchmark.signatureHashFromStruct                        avgt   10   7584.723 ± 191.651   ns/op
EIP712Benchmark.signatureHashFromStruct:gc.alloc.rate.norm     avgt   10   3040.023 ±   0.001    B/op

EIP712Benchmark.signatureHashFromTypedData                     avgt   10  13657.477 ±  73.282   ns/op
EIP712Benchmark.signatureHashFromTypedData:gc.alloc.rate.norm  avgt   10   9168.041 ±   0.001    B/op

EIP712Benchmark.typedDataFromStruct                            avgt   10     82.254 ±   0.798   ns/op
EIP712Benchmark.typedDataFromStruct:gc.alloc.rate.norm         avgt   10    312.000 ±   0.001    B/op
```
