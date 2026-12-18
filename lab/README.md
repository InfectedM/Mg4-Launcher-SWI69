# MG4 Launcher Lab

Esta edição de diagnóstico usa o pacote `pt.infectedm.mg4.launcher` e uma chave própria. Pode coexistir com a versão de produção `com.mg4.launcher`. Não se regista como ecrã inicial, não tem acesso à Internet, não instala atualizações e não inclui serviços de acessibilidade nem comandos do launcher.

## Teste no SWI69

Com o carro estacionado, mantém a versão de produção instalada. Instala o Lab sem conceder permissões adicionais, para medir as permissões que o sistema atribui por defeito.

```bash
adb install -r build-lab/MG4Launcher-0.5.6-lab.apk
adb shell am start -n pt.infectedm.mg4.launcher/.LabActivity
```

Também podes abrir **MG4 Launcher Lab** na gaveta de aplicações. Cada abertura ou toque em **Repetir teste** recolhe uma amostra.

- **Veículo** mostra as leituras disponíveis no SWI69. Os valores de modo, regeneração, pressão e assistência são os códigos brutos do veículo. O acesso de leitura não prova que o sistema permita executar comandos.
- **Permissões** compara as permissões do Lab e do launcher instalado. As diferenças aparecem primeiro. «Indisponível» indica que o sistema não expõe a permissão. «Negada» indica que a permissão existe mas o pacote não a tem. Uma diferença também pode resultar de permissões concedidas anteriormente à aplicação de produção.
- **Certificados** mostra as impressões digitais SHA-256 do Lab, do launcher e do Android.

O relatório local é substituído a cada teste. Copia-o antes de desinstalar o Lab.

```bash
adb pull /sdcard/Android/data/pt.infectedm.mg4.launcher/files/lab.txt ./mg4-lab.txt
```

Para remover apenas o Lab, usa `adb uninstall pt.infectedm.mg4.launcher`.

## Compilação

Executa `./build.sh --lab` a partir da raiz do projeto. O APK fica em `build-lab/`. O script usa apenas os ficheiros locais `~/.mg4-signing/infectedm.p12` (alias `infectedm`) e `~/.mg4-signing/infectedm.pass` (uma linha com a palavra-passe). A compilação normal continua a usar a chave de produção. Guarda uma cópia cifrada das chaves e das palavras-passe fora deste projeto.
