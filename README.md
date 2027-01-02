# MG4 Launcher · SWI69 Color Radio

O **MG4 Launcher** reúne os comandos de condução, a climatização, o rádio e a gestão de energia no ecrã inicial do MG4 com **SWI69 Color Radio**. O cockpit adapta-se à condução, ao estacionamento e ao carregamento.

[![Transferir APK 0.6.0 Beta 5](https://img.shields.io/badge/Transferir_APK-0.6.0_Beta_5-00674F?style=for-the-badge&logo=android&logoColor=white)](releases/MG4Launcher-SWI69-0.6.0-beta.5.apk?raw=true)
[Notas da versão](CHANGELOG.md#060-beta5-fork-infectedm) · [Histórico completo](CHANGELOG.md) · [Versão estável](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/latest)

![Cockpit diurno com autonomia, pressão dos pneus, rádio FM e atalhos de condução](screenshots/0.5.9-beta.2/estacionamento.png)

**A 0.6.0 Beta 5 (compilação 74)** é uma versão de teste. O cartão multimédia passa a ser transparente e deixa ver a paisagem do launcher por trás do leitor. Inclui as correções de segurança da Beta 3 nos vidros, no arranque, na câmara de marcha-atrás e no desembaciamento rápido, e as barras da MG escondidas durante as chamadas. Se tens a Beta 2 com o fecho automático dos vidros ligado, atualiza. Falta validar no MG4 a leitura do cartão com sol, os vidros, o desembaciamento e as barras nas chamadas. A [versão estável](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/latest) é a 0.5.9.

[Compatibilidade](#compatibilidade) · [Instalação](#instalação) · [Cockpit](#cockpit) · [Android Auto e CarPlay](#android-auto-e-carplay) · [Climatização e energia](#climatização-e-energia) · [Rádio e multimédia](#rádio-e-multimédia) · [Definições](#definições) · [Recuperação](#recuperação) · [Diagnóstico](#diagnóstico) · [Compilação](#compilação)

*Capturas da 0.5.9 Beta 4 e de versões anteriores num emulador a 1920 × 720. Os dados do veículo, o mapa, as aplicações, a meteorologia e as sessões multimédia são exemplos simulados. O gesto e a leitura da regeneração ainda precisam de validação no carro.*

> [!WARNING]
> Para remover o launcher, usa **Definições → Sistema → Desinstalar MG4 Launcher**. Esta opção repõe o início MG antes de remover a aplicação. A desinstalação pelo menu Apps do Android pode deixar o carro sem ecrã inicial. Se o ecrã ficar em «Smartphone starting», consulta a [recuperação](#recuperação).

## Compatibilidade

Confirma o **prefixo do firmware** antes de instalar. O projeto destina-se ao SWI69 Color Radio do MG4 EH32 com Android 9. A referência de teste do projeto é o MG4 Standard MY23 R45, com firmware `SWI69-29958-1100R45`. O equipamento e os serviços disponíveis variam entre carros.

Com um computador ligado por [ADB](https://developer.android.com/tools/releases/platform-tools), consulta a versão do sistema.

```bash
adb shell getprop ro.build.mt2712.version
```

| Prefixo | Projeto a utilizar |
|---|---|
| `SWI69-` | Este repositório |
| `SWI68-` | [MG4 Launcher SWI68](https://github.com/ernestomicco2026-cell/Mg4-Launcher-SWI68) |
| `SWI132-` | [MG4 Launcher SWI132](https://github.com/ernestomicco2026-cell/Mg4-Launcher-SWI132) |
| `SWI133-` | [MG4 Launcher SWI133](https://github.com/ernestomicco2026-cell/Mg4-Launcher-SWI133) |

Se a resposta vier vazia ou indicar outro prefixo, confirma o firmware antes de prosseguir.

> [!IMPORTANT]
> Ao arrancar, o launcher tenta desinstalar as versões autónomas de **MG4 Clima**, **MG4 Radio** e **MG4 Energia** para evitar que duas aplicações tentem substituir o mesmo ecrã de origem. Guarda primeiro quaisquer dados dessas aplicações que queiras conservar.

## Instalação

Faz a instalação com o carro estacionado em P.

- **Se já tens a 0.5.9 ou uma das betas**, liga o carro ao Wi-Fi, abre **Definições → Sistema → Atualizações**, ativa **Descarregar versões beta** e toca em **Verificar**. Quando a transferência terminar, toca em **Instalar**.
- **Em alternativa**, instala o [APK 0.6.0 Beta 5](releases/MG4Launcher-SWI69-0.6.0-beta.5.apk?raw=true) por cima da versão atual.

### Por pen USB

1. Copia o APK para uma pen FAT32 ou exFAT e liga-a ao carro.
2. Abre o APK no gestor de ficheiros do sistema de infoentretenimento.
3. Se o Android pedir autorização, seleciona **Definições → Permitir desta origem** para esse gestor e volta atrás.
4. Toca em **Instalar**. Prime o botão físico **Início** e, se o Android apresentar a escolha, seleciona **MG4 Launcher → Sempre**.

Sem acesso ao gestor de ficheiros ou se o firmware bloquear a instalação, usa ADB.

### Por computador

Na pasta onde guardaste o APK, verifica se o carro aparece como dispositivo autorizado. Se houver vários dispositivos, seleciona o carro com `adb -s SERIAL` em cada comando.

```bash
adb devices
adb install -r -f MG4Launcher-SWI69-0.6.0-beta.5.apk
adb shell cmd package set-home-activity com.mg4.launcher/.MainActivity
adb shell am start -n com.mg4.launcher/.MainActivity
```

Se o botão **Início** continuar a abrir o ecrã MG, verifica **Definições → Início e apps → Usar como início predefinido** e qualquer aplicação que remapeie os botões físicos.

### Atualizações

Abre **Definições → Sistema → Atualizações**. O launcher procura apenas versões estáveis por predefinição, mesmo após instalares uma beta manualmente.

- Ativa **Descarregar versões beta** para procurar de imediato a versão mais recente, incluindo versões de teste. As betas podem ter falhas.
- Quando há uma beta mais recente, o launcher descarrega o APK por Wi-Fi e verifica a assinatura. A instalação precisa da tua confirmação. Com o carro parado em P, toca em **Instalar**.
- Para voltar a receber apenas versões estáveis, desativa a opção. O launcher remove a beta em espera e mantém a versão instalada até sair uma versão estável mais recente.

![Descarregar versões beta nas definições do sistema, desligado por predefinição](screenshots/0.5.9-beta.2/atualizacoes.png)

Para procurar atualizações manualmente, liga o carro à internet e toca em **Verificar**. O launcher também verifica periodicamente se há versões novas e apresenta as opções **Atualizar** e **Mais tarde**. Uma versão estável marcada como mínima obrigatória pode instalar-se automaticamente com o carro em P. O modo oficina suspende a instalação.

A verificação manual consulta o [manifesto de versões](releases/latest.json) na `main` e as releases do GitHub. Se uma das fontes falhar, pode usar a outra. Antes de instalar, o launcher verifica o tamanho, o pacote, a versão e o SHA-256 quando disponível. Volta a verificar se o carro está em P e se o modo oficina está desligado antes de entregar o APK ao Android.

Para conferir o ficheiro num computador, executa `sha256sum MG4Launcher-SWI69-0.6.0-beta.5.apk` e compara o resultado com o valor abaixo.

```text
cfd8695befd31501e02f4d9fc272ddb4bbe532d8a13cd6bdcb531c0a6de0b855
```

## Cockpit

![Cockpit noturno em P com os atalhos Apps e Energia e as favoritas do rádio](screenshots/0.5.9-beta.2/noite.png)

[Vídeo do cockpit](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/download/v0.5.7/MG4-regeneracao.mp4) · [Regeneração em detalhe](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/download/v0.5.7/MG4-regeneracao-detalhe.mp4) · Vídeos da versão 0.5.7

**Toca na imagem do carro** para abrir Energia. **Mantém o dedo sobre o carro** para abrir as definições. **Desliza para a esquerda** para abrir a gaveta de aplicações.

| Situação | O que muda no ecrã |
|---|---|
| Em condução | A autonomia e o título da música ou estação ganham destaque. |
| Estacionado em P | O painel pode mostrar o limite de carga e os atalhos Apps e Energia que ainda não estejam fixados na barra. |
| A carregar | A percentagem passa para primeiro plano. Por baixo do carro aparecem potência, tempo restante e limite de carga. Um traço indica que a leitura não está disponível. |
| Em marcha-atrás | Os atalhos de estacionamento desaparecem e a projeção no painel fica suspensa. |

| Estacionado | A carregar |
|---|---|
| ![Cockpit em P com os atalhos Apps e Energia](screenshots/0.5.9-beta.2/estacionamento.png) | ![Carregamento a 7,1 kW com tempo restante e limite de 90%](screenshots/0.5.9-beta.2/carga.png) |

O cenário acompanha a altura do sol ao longo do dia. Com a meteorologia ativa em **Definições → Início**, o fundo também acompanha as condições apresentadas ao lado da temperatura exterior. Sem informação meteorológica, mantém a variação da luz ao longo do dia.

### Estado do veículo

Os mínimos, médios e faróis de nevoeiro acompanham os sinais recebidos. Com o cabo ligado em P, a ficha aparece sobre a tomada quando a animação de carga não está visível. A ficha indica a ligação do cabo. Consulta o estado de carga e a potência para confirmar se o carro está a carregar.

Em andamento para a frente, um fluxo turquesa das rodas para o centro do carro indica energia a regressar à bateria. A intensidade acompanha a potência instantânea medida pelo sistema de gestão da bateria, independentemente do nível de regeneração escolhido. O efeito desaparece quando a recuperação termina ou a leitura deixa de estar disponível.

### Comandos do condutor

| Assistência à condução | Conforto |
|---|---|
| ![Painel de assistência com LKA, One Pedal, ACC e resposta do pedal do travão](screenshots/0.5.9-beta.2/assistencia.png) | ![Banco do condutor no nível 2, volante aquecido e banco do passageiro desligado](screenshots/0.5.9-beta.2/conforto.png) |

| Comando | Utilização |
|---|---|
| **Modo** e **Regeneração** | Toca no respetivo botão para percorrer as opções disponíveis no carro. |
| **Assistência** | Abre os comandos de manutenção na faixa (LKA), One Pedal, ACC/TJA, resposta do pedal do travão e aquecimento da bateria, conforme o equipamento. Os pontos indicam funções ativas. |
| **Conforto** | Ajusta o aquecimento de cada banco dianteiro e do volante. Um toque longo no botão atua diretamente no banco do condutor. |
| **Temperatura** e **ventilador** | Usa as setas para ajustar. Toca no valor ou no ventilador para abrir a climatização. Um toque longo no ventilador liga ou desliga o sistema. |
| **Nevoeiro traseiro** | Liga ou desliga a luz, com as luzes em Auto ou médios. O botão dos faróis dianteiros só aparece nos carros que os têm. |

Para escolher os comandos visíveis, abre **Definições → Barra e botões → Itens do grupo Condução**. O lado do condutor pode ser detetado automaticamente ou escolhido em **Definições → Carro**.

### Barra inferior e aplicações

1. Abre **Definições → Barra e botões → Atalhos da barra**.
2. Ativa até **cinco** atalhos. Para trocar um quando a lista já está cheia, desativa primeiro um dos selecionados.
3. Arrasta a pega **≡** para ordenar e escolhe **Normal**, **Grande** ou **Muito grande**.
4. Fecha as definições para aplicar a disposição.

Podes misturar aplicações instaladas com atalhos para Telefone, Rádio, câmara 360°, Energia, Apps, definições e projeção. O atalho da projeção só aparece com o telemóvel ligado. O espaço livre da barra pode mostrar contactos favoritos ou aplicações, em **Painel ao lado do clima**. A disponibilidade desse espaço depende do tamanho e do agrupamento dos comandos.

Com os comandos de aquecimento separados, a barra realça a laranja cada banco e o volante quando estão ligados.

### Definições rápidas

Toca no botão do canto inferior direito para ajustar o brilho ou ligar e desligar o Bluetooth e o Wi-Fi. Se o carro os disponibilizar, o painel mostra também o ecrã desligado, o fecho das portas e o ESC. O launcher pede confirmação antes de cortar uma ligação ativa ou desligar o ESC. Desligar o ecrã e destrancar as portas exige o carro parado em P.

O botão **Auto** ajusta o brilho pela altura do sol, pelas nuvens e pelos mínimos. Em Auto, move o cursor para ensinar o brilho que preferes para a luz desse momento. A função vem desligada e continua ativa com o Android Auto à frente.

O painel fecha ao tocar fora, com a tecla **Início**, ao abrir outra aplicação em ecrã inteiro ou após 15 segundos sem interação. O botão mantém-se no launcher com o Android Auto ou o CarPlay ligado.

### Gaveta de aplicações

**Desliza para a esquerda** no cockpit para abrir a gaveta. A secção **Carro** reúne os comandos e as aplicações do veículo. Em **Outras aplicações** aparecem os restantes atalhos disponíveis no Android, incluindo o gestor de ficheiros e o Task Manager, se instalados. A secção desaparece quando está vazia.

| Gaveta de aplicações | Editar a visibilidade |
|---|---|
| ![Aplicações do carro e outras aplicações disponíveis no emulador](screenshots/0.5.9-beta.2/apps.png) | ![Modo de edição com marcas nos atalhos visíveis e botão Concluído](screenshots/0.5.9-beta.2/editar.png) |

Para recuperar um atalho oculto, toca em **Editar**, seleciona a aplicação e toca em **Concluído**. A gaveta filtra os nomes exatos «ACTUALIZAR» e «Atualizar», mesmo no modo de edição. Para desinstalar uma aplicação instalada por ti, mantém o dedo sobre o ícone fora do modo de edição. A opção só aparece quando o Android o permite.

## Android Auto e CarPlay

Com o Android Auto ligado, toca em **Android Auto** na coluna esquerda ou no atalho de projeção da barra inferior para abrir em ecrã inteiro. Mantém premido o botão lateral para ouvir o áudio do Android Auto sem sair do cockpit.

Para usar o CarPlay no painel, escolhe **Definições → Início → CarPlay no painel → Do launcher**. Toca no botão lateral **CarPlay** para alternar entre a projeção e a multimédia ou mantém premido para abrir em ecrã inteiro. Para mostrar o CarPlay no painel ao ligar o telemóvel, escolhe **Ao ligar o telemóvel → No painel**.

Durante chamadas e em marcha-atrás, a projeção no painel fica suspensa. Se o firmware recusar a janela, usa a opção de ecrã inteiro.

**Climatização sobre a projeção em ecrã inteiro** · Em **Climatização → Definições → Abertura da climatização → Clima durante o Android Auto e o CarPlay**, escolhe **Gesto superior**. Desliza para baixo a partir da marca no centro do rebordo superior para ajustar a temperatura, a ventilação ou o A/C sem sair da projeção. O painel fecha com **×**, ao tocar fora dele ou após seis segundos sem interação. Um toque no mapa continua a chegar à aplicação de navegação.

O gesto fica suspenso durante chamadas, em marcha-atrás e com a câmara ativa. Podes manter o **Botão flutuante** para abrir a climatização completa ou escolher **Desligado**. A atualização mantém a tua escolha anterior.

| Escolha do atalho | Painel sobre o mapa simulado |
|---|---|
| ![Opções de climatização durante a projeção](screenshots/0.5.9-beta.4/clima-atalhos.png) | ![Controlo de temperatura, ventilação e A/C sobre o mapa](screenshots/0.5.9-beta.3/gesto-clima.png) |

[Ver a demonstração do gesto na Beta 3](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/download/v0.5.9-beta.3/MG4-Clima-Gesto.mp4)

> [!NOTE]
> **Indicações de navegação no cockpit** · Desde a Beta 5 (compilação 64), o launcher consulta as indicações quando o telefone liga, cerca de três segundos depois e ao regressar ao cockpit. Durante a sessão, repete a leitura a intervalos de cerca de 15 segundos. A faixa funcionou com dados simulados. Num MG4 com o Waze e uma rota ativa, os serviços consultados não forneceram manobras. Esta limitação mantém-se na Beta 6.
>
> Se a faixa ficar vazia, estaciona em P, mantém o telemóvel ligado e a rota ativa, volta ao cockpit e aguarda cerca de 20 segundos. Em **Definições → Sistema**, usa **Guardar registo** antes de reiniciar ou desligar a projeção.
>
> Os campos `carplay.tbt.*` distinguem as leituras do launcher dos eventos da sessão RemoteUI, da reprodução e da aplicação AllGo. Incluem a consulta do estado da projeção e a presença de campos conhecidos nos metadados. O diagnóstico de navegação omite nomes de ruas e destinos. O campo `home.guidance` explica a visibilidade da faixa.

A faixa acima do carro depende dos dados de navegação que o serviço de projeção do veículo disponibiliza. Quando recebe esses dados, o launcher pode mostrar a distância à próxima manobra, a rua e a hora prevista de chegada em condução ou em P. A faixa fica oculta durante o carregamento e em marcha-atrás.

## Climatização e energia

| Climatização | Energia |
|---|---|
| ![Climatização de dia com o aquecimento do volante e do banco do condutor](screenshots/0.5.9-beta.4/clima-dia.png) | ![Carregamento de dia com limite de 80% e corrente AC de 16 A](screenshots/0.5.9-beta.4/energia-dia.png) |
| ![Climatização de noite com os comandos de temperatura e ventilação](screenshots/0.5.9-beta.4/clima-noite.png) | ![Energia de noite com a potência e a hora prevista de fim de carga](screenshots/0.5.9-beta.4/energia-noite.png) |

**Climatização.** Neste ecrã tens o A/C, a recirculação, o AUTO, o ECO, a distribuição do ar e o desembaciamento. O laranja identifica os aquecimentos ativos. Os traços por baixo de cada banco indicam o nível selecionado.

Na roda dentada, abre **Ecrã** para escolher o tablier, as animações do ar e as legendas. Em **Abertura da climatização** podes configurar o fecho automático, o joystick do volante e o acesso à climatização durante o [Android Auto e o CarPlay](#android-auto-e-carplay).

**Manter o A/C desligado.** Ativa esta opção em **Climatização → Definições → [Climatização automática](screenshots/0.5.9-beta.4/clima-automatico.png)**. Se o A/C estava desligado e o carro o ligar ao ajustar a temperatura, o launcher volta a desligá-lo cerca de 700 ms após o último ajuste. Funciona na barra inferior, no ecrã de climatização, com o joystick, no painel flutuante e ao aplicar a temperatura de arranque. A opção vem desativada, só atua em modo manual e respeita o botão do A/C e o desembaciamento dianteiro. Os ajustes feitos na aplicação original da MG ficam de fora.

A substituição da app original depende do serviço de acessibilidade `ClimateGuard`. Se a versão da app MG for desconhecida, abre **Climatização → Definições → Ferramentas** e segue a verificação antes de ativar a substituição.

**Energia.** Toca no carro para consultar a carga, programar horários, ajustar o limite e a corrente AC ou ver consumos e estatísticas. A barra verde mostra a carga atual. O cursor e a percentagem acima da barra indicam o limite escolhido. A descarga para equipamentos externos (V2L) depende do veículo. Em **Barra e botões → Botões de carregamento** podes acrescentar comandos rápidos, incluindo iniciar ou parar e desbloquear a tomada.

Em **Energia → Programa**, podes editar o início e o fim mesmo com a programação desligada. Confirma o intervalo completo em **Ativar**. Se o horário mudar ou a ligação à bateria for interrompida, volta a verificar os valores antes de repetir o pedido.

O teste de comandos de Energia exige que o carro esteja ligado, parado em P e com o cabo desligado. Se o teste for interrompido e aparecer um aviso de reposição, verifica no ecrã os valores que ficaram definidos, incluindo o horário.

A animação de carga usa um pacote da cor escolhida em **Definições → Carro**. A informação de carga continua disponível sem a animação.

## Rádio e multimédia

| Android Auto com capa | Bluetooth sem capa |
|---|---|
| ![Leitor diurno com capa e barra interativa](screenshots/0.5.9-beta.2/android-auto.png) | ![Leitor noturno com disco de vinil](screenshots/0.5.9-beta.2/bluetooth.png) |

O leitor mostra a fonte, o artista e até duas linhas para o título. Quando o telemóvel envia a duração, podes acompanhar o progresso da música. Se a barra tiver um cursor, toca ou arrasta para mudar de posição.

| Rádio de dia | Rádio de noite |
|---|---|
| ![Rádio FM com escala de frequências e favoritas](screenshots/0.5.9-beta.4/radio-dia.png) | ![Rádio FM com os controlos de reprodução e a estação atual em destaque](screenshots/0.5.9-beta.4/radio-noite.png) |

- Seleciona Rádio, USB, Bluetooth ou outra fonte disponível no topo. No rádio, escolhe FM ou DAB conforme o equipamento.
- Na fila inferior do cartão de rádio, toca numa favorita para a ouvir ou mantém premido para a remover. Toca na frequência ou no logótipo para abrir a aplicação Rádio e aceder à lista completa e à pesquisa. No ecrã de rádio, podes atribuir um nome a uma frequência FM sem identificação RDS.
- Em **Definições → Rádio e logótipos**, escolhe os países, consulta a versão dos pacotes e procura atualizações. Para usar imagens próprias, coloca os ficheiros em `MG4Launcher/logos/` no carro ou numa pen USB. Os logótipos locais têm prioridade.

## Definições

Mantém o dedo na imagem do carro ou toca na roda dentada da gaveta de aplicações. No canto inferior esquerdo podes consultar a versão instalada.

![Definições do carro com a cor Camden Grey, animação de carregamento e seleção de jantes](screenshots/0.5.8/definicoes.png)

| Secção | O que podes ajustar |
|---|---|
| **Carro** | Cor, jantes, tejadilho, posição do volante e animação de carregamento. |
| **Vidros** | Fecho automático ao sair, atraso, aviso sonoro e comportamento por vidro. Vem desligado. |
| **Ao ligar** | Modo de condução, regeneração, climatização e perfis associados a um telemóvel. Usa **Não mexer** para conservar um estado e **Última aplicação** para consultar a confirmação do carro. |
| **Início** | Data, autonomia, percentagem, unidades, TPMS, temperaturas, meteorologia, navegador, projeção e fontes de áudio. |
| **Barra e botões** | Atalhos, tamanho da barra, assistência, carregamento, câmara 360° e farol de nevoeiro traseiro. Desativa **Botões agrupados** para mostrar também os aquecimentos na barra. |
| **Rádio e logótipos** | Países e pacotes de logótipos. |
| **Aspeto** | Tema automático, diurno ou noturno, dimensões dos comandos e aplicações e idioma. |
| **Início e apps** | Início predefinido, arranque seguro, modo oficina, regresso após marcha-atrás e dongle sem fios. |
| **Sistema** | Atualizações, verificação de funções, diagnóstico, registos e desinstalação. |

### Perfis e automatizações

As opções de **Vidros** e **Ao ligar** podem enviar comandos ao carro sem um novo toque. Ambas vêm desligadas.

- **Aplicar ao ligar** executa as escolhas uma vez quando o carro entra em READY após pelo menos dez minutos fora desse estado. Para testar sem esperar por um novo arranque, usa **Aplicar agora** em READY, com o carro parado em P, e consulta **Última aplicação**.
- **Modo e regeneração** · Se as escolhas já estiverem definidas e o carro estiver em P antes de entrar em READY, o launcher procura o sinal a cada 250 ms durante até 30 segundos, mesmo com outra aplicação no ecrã. Se um perfil associado a um telemóvel puder alterar as escolhas, o launcher aguarda a seleção do perfil.
- **Confirmação do arranque** · Cada comando automático exige READY, P e velocidade inferior a 1 km/h. Ao fim de quatro segundos, o launcher confirma os valores enviados e pode repetir a tentativa uma vez. Se detetar que o carro saiu de P ou iniciou a marcha, voltar a P não reativa a tentativa. O campo `start.ready` do diagnóstico identifica a leitura que detetou READY, a posição da caixa e a velocidade.
- **Climatização ao ligar** mantém as opções de temperatura, ventilação, direção do ar, ECO e recirculação. A atualização elimina a antiga escolha de A/C do perfil e preserva a preferência **Manter o A/C desligado** do Clima.
- **Perfis de condução** permitem associar um perfil a um telemóvel. A aplicação automática exige P e dá prioridade ao perfil do telefone sobre o de arranque. Uma seleção manual tem prioridade sobre ambos.
- **ACC/TJA** segue o ciclo Desligado → ACC → TJA → Desligado. O botão e os perfis manuais permitem mudar o modo em andamento. Em marcha-atrás ou sem leitura válida da marcha, o launcher bloqueia o comando. A confirmação demora cerca de um segundo. Num perfil manual, volta a aplicar as restantes opções com o carro parado.
- **ACC/TJA no arranque** aguarda uma leitura em READY, em P e abaixo de 1 km/h. Sair de READY, alterar o perfil ou escolher o modo à mão cancela a alteração pendente. Um perfil ativado por Bluetooth mantém o ACC/TJA e o LKA.
- **Vidros** permite escolher o atraso, o aviso sonoro e o modo de cada vidro. Depois de uma viagem que cumpra os critérios configurados, a contagem começa quando o carro sai de READY em P, ou seja, ao abrir a porta do condutor ou ao desligar o carro. Voltar a ligar o carro, sair de P ou mexer no vidro do condutor cancela a contagem.

## Recuperação

| Objetivo | Percurso |
|---|---|
| Abrir o início MG uma vez | **Definições → Início e apps → Abrir o ecrã inicial original MG** |
| Usar o início MG durante 1, 3 ou 7 dias | **Definições → Início e apps → Modo oficina**. O launcher regressa no fim do prazo. |
| Manter o início MG por tempo indeterminado | Desativa **Usar como início predefinido** em **Início e apps**. Para voltar ao launcher, pode ser necessário usar ADB. |
| Remover esta aplicação | **Definições → Sistema → Desinstalar MG4 Launcher** |

Se desativaste o launcher como início predefinido e ele continua instalado, podes voltar a selecioná-lo por ADB.

```bash
adb shell cmd package set-home-activity com.mg4.launcher/.MainActivity
```

**Se o sistema ficar em «Smartphone starting»** depois de remover o launcher, o ecrã inicial MG pode ter ficado desativado. Se conseguires abrir o gestor de ficheiros, instala por USB e abre o [MG4 Ripristino Home](https://github.com/ernestomicco2026-cell/Mg4-Launcher-SWI68/raw/main/releases/MG4HomeRescue-1.0.apk), ferramenta de recuperação do autor original.

## Diagnóstico

Em **Definições → Sistema**, começa pela **Verificação de funções**. O teste lê os serviços disponíveis no teu carro. Em **Diagnóstico dos serviços do carro** podes consultar valores e erros recentes.

| Sintoma | Primeira verificação |
|---|---|
| Faltam os valores dos pneus | Ativa **Início → Pressão dos pneus (TPMS)** e confirma se o carro fornece as leituras. |
| Um botão está cinzento ou ausente | Confirma o equipamento, a ligação aos serviços e a seleção em **Barra e botões**. |
| O CarPlay só abre em ecrã inteiro | Confirma a opção do painel e a preferência **Ao ligar o telemóvel**. Nem todos os firmwares aceitam a projeção numa janela. |
| Uma atualização não aparece | Verifica a ligação à internet, o modo oficina e a [versão publicada](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/latest). |

Para [reportar um problema](https://github.com/InfectedM/Mg4-Launcher-SWI69/issues/new), indica o firmware, a versão do launcher, os passos para reproduzir e o resultado observado. **Guardar registo** escreve em `Download/MG4Launcher/` e, se estiver ligada uma pen USB, também em `MG4Launcher/logs/`. Revê e remove dados pessoais antes de partilhar qualquer ficheiro num issue público.

<details>
<summary>Comandos ADB para diagnóstico</summary>

Reiniciar o launcher sem desligar o carro.

```bash
adb shell am force-stop com.mg4.launcher
adb shell am start -n com.mg4.launcher/.MainActivity
```

Consultar eventos em tempo real ou copiar o diagnóstico local.

```bash
adb logcat -s MG4L MG4Climate
adb pull /sdcard/Android/data/com.mg4.launcher/files/diagnostics.txt
```

</details>

## Privacidade e comunicação com o carro

O launcher comunica com os serviços do SWI69 para ler o estado do veículo e executar os comandos selecionados. Usa a acessibilidade para integrar os ecrãs de clima, rádio e energia. As funções de início predefinido e arranque seguro podem alterar qual ecrã inicial está ativo.

- **Registos.** Este fork guarda os diagnósticos localmente. Não os envia automaticamente.
- **Meteorologia.** A opção vem ligada em **Definições → Início**. Se não houver dados da app do carro, o launcher pode consultar o [Open-Meteo](https://open-meteo.com/) com latitude e longitude arredondadas a uma casa decimal. O brilho automático usa a nebulosidade dessa mesma resposta.
- **Transferências.** O launcher consulta o GitHub para atualizações, avisos, animações e pacotes de logótipos. A pesquisa de logótipos FM também pode usar o [Radio Browser](https://www.radio-browser.info/).

## Compilação

A compilação de produção requer os ficheiros locais `~/.mg4-signing/platform.p12` e `~/.mg4-signing/platform.pass` (uma linha com a palavra-passe). O diretório deve ter permissões `700` e os ficheiros `600`. Mantém uma cópia de segurança cifrada fora do repositório. A chave de produção já esteve pública. A remoção da árvore atual não apaga o histórico nem substitui a chave.

Usa Linux, Bash, JDK 17 ou superior, Python 3, `curl`, `zip` e `unzip`. O [script de compilação](build.sh) usa AAPT2, javac e D8, sem Gradle. Se faltarem as dependências Android externas, o script transfere-as e verifica o SHA-256.

```bash
python3 tools/i18n.py
./build.sh
```

Para compilar e executar os testes locais sem uma chave de assinatura, usa `./build.sh --check`. A verificação produz um APK sem assinatura em `build/check/unsigned.apk` e corre também nos pedidos de integração.

A versão vem de [`version.properties`](version.properties). Para a 0.6.0 Beta 5, o resultado é `build/MG4Launcher-0.6.0-beta.5.apk`, assinado com os esquemas v1 e v2.

Edita os textos em [`tools/i18n.py`](tools/i18n.py) e [`tools/i18n_pl.py`](tools/i18n_pl.py). O gerador atualiza os recursos de português, inglês, italiano, espanhol, alemão, francês, turco e polaco. Evita editar diretamente os ficheiros `strings.xml` gerados.

O emulador Android 9 (API 28) permite testar o desenho e as interações. Os serviços do veículo, os comandos físicos e a projeção AllGo exigem validação no hardware correspondente.

### Onde encontrar o código

| Componente | Responsabilidade |
|---|---|
| [HomeView](app/java/com/mg4/launcher/ui/HomeView.java) | Distribuição dos comandos, estados do cockpit e alternância entre multimédia e projeção. |
| [VehicleClient](app/java/com/mg4/launcher/svc/VehicleClient.java) | Estado do carro, bateria, climatização e comandos aos serviços do SWI69. |
| [MediaClient](app/java/com/mg4/launcher/svc/MediaClient.java) | Fontes de áudio, sessões multimédia e indicações de navegação. |
| [NavWindow](app/java/com/mg4/launcher/ui/NavWindow.java) | CarPlay e navegador local no painel multimédia. |
| [Clima](app/java/com/mg4/launcher/climate/), [Rádio](app/java/com/mg4/launcher/radio/) e [Energia](app/java/com/mg4/launcher/energy/) | Ecrãs integrados no APK. |
| [Updater](app/java/com/mg4/launcher/svc/Updater.java) | Consulta de versões, transferência e verificação de atualizações. |

## Sobre este fork

Este fork independente parte do [MG4 Launcher SWI69](https://github.com/ernestomicco2026-cell/Mg4-Launcher-SWI69) de [Ernesto Micco](https://github.com/ernestomicco2026-cell). As versões e as atualizações seguem o calendário deste repositório. A 0.5.0 adaptou funcionalidades do original até à 0.7.0. As alterações posteriores do projeto original são avaliadas individualmente.

Este launcher deve muito a outros autores da comunidade MG4:

| Autor e projeto | O que trouxe a este fork |
|---|---|
| **Ernesto Micco** · [MG4 Launcher SWI69](https://github.com/ernestomicco2026-cell/Mg4-Launcher-SWI69) | Base de todo o launcher. |
| **Ernesto Micco** · [MG4 Clima](https://github.com/ernestomicco2026-cell/HVAC-Clima-MG4), [MG4 Radio](https://github.com/ernestomicco2026-cell/MG4-Radio) e [MG4 Energia](https://github.com/ernestomicco2026-cell/MG4-Energy) | Ecrãs de climatização, rádio e energia. |
| **Skittle6938** · [WinClose](https://github.com/Skittle6938/winclose) | Fecho automático dos vidros: condições para armar, contagem ao abrir ou fechar a porta, aviso sonoro, modos Auto, Pulso e Desligado e ligação aos serviços do carro. O código do launcher foi adaptado a partir do WinClose. |
| **Skittle6938** · [MG4Dash](https://github.com/Skittle6938/MG4Dash) | Comandos do ecrã desligado, das portas e do ESC, arranque seguro com o ecrã inicial MG, ideia do brilho automático e das barras escondidas durante as chamadas. |
| **SliDeeN** · [MG4Control](https://github.com/SliDeeN/MG4Control) | Modos de condução, regeneração e One Pedal, definições aplicadas ao ligar, aquecimento da bateria, comando dos vidros pelo CarService, comandos das definições rápidas e [preservação do A/C desligado](https://github.com/SliDeeN/MG4Control/issues/208). |

A meteorologia usa dados do [Open-Meteo](https://open-meteo.com/) e a pesquisa de logótipos FM pode usar o [Radio Browser](https://www.radio-browser.info/).

O código foi reescrito ou adaptado em Java para este fork. O mérito da descoberta do funcionamento destes sistemas pertence aos autores indicados, e cada projeto mantém a sua própria licença. Podes [apoiar o autor do launcher original](https://paypal.me/ErnestoMicco?locale.x=it_IT&country.x=IT).

A imagem do carro deriva de uma fotografia oficial MG. As marcas e imagens pertencem aos respetivos proprietários. Este projeto é independente, sem afiliação ou aprovação da MG Motor ou da SAIC Motor.

## Versões

[0.6.0 Beta 5](CHANGELOG.md#060-beta5-fork-infectedm) · Cartão multimédia transparente, com a paisagem do launcher por trás do leitor.

[0.6.0 Beta 4](CHANGELOG.md#060-beta4-fork-infectedm) · Efeito de vidro no cartão multimédia, com as cores da capa por trás do texto e botões foscos.

[0.6.0 Beta 3](CHANGELOG.md#060-beta3-fork-infectedm) · Correções de segurança: vidros, falhas ao arrancar, câmara de marcha-atrás e desembaciamento rápido. Ecrã inteiro durante as chamadas.

[0.6.0 Beta 2](CHANGELOG.md#060-beta2-fork-infectedm) · Fecho automático dos vidros corrigido: já não desiste quando o carro falha uma resposta ao desligar.

[0.6.0 Beta 1](CHANGELOG.md#060-beta1-fork-infectedm) · Brilho automático e cartão multimédia sem rebordo, com a capa a desvanecer por trás do texto.

[0.5.9](CHANGELOG.md#059-fork-infectedm) · Definições rápidas, arranque em READY, climatização sobre a projeção e canal beta opcional.

[0.5.9 Beta 9](CHANGELOG.md#059-beta9-fork-infectedm) · Ecrã desligado, portas e ESC nas definições rápidas, e botão do nevoeiro traseiro na barra.

[0.5.9 Beta 8](CHANGELOG.md#059-beta8-fork-infectedm) · Botão das definições rápidas sempre presente no launcher, também com o Android Auto ou o CarPlay ligado.

[0.5.9 Beta 7](CHANGELOG.md#059-beta7-fork-infectedm) · Painel de definições rápidas, barra inferior sem o leitor compacto e One Pedal desligado antes de aplicar outro nível de regeneração.

[0.5.9 Beta 6](CHANGELOG.md#059-beta6-fork-infectedm) · Deteção mais rápida de READY para aplicar o modo de condução e a regeneração antes de sair de P.

[0.5.9 Beta 5](CHANGELOG.md#059-beta5-fork-infectedm) · Modo de condução e regeneração logo ao entrar em READY em P, com confirmação em «Última aplicação». A compilação 64 amplia o diagnóstico de navegação do Android Auto.

[0.5.9 Beta 4](CHANGELOG.md#059-beta4-fork-infectedm) · Climatização, Rádio e Energia com os mesmos controlos, cores e resposta ao toque do cockpit.

[0.5.9 Beta 3](CHANGELOG.md#059-beta3-fork-infectedm) · Gesto opcional para ajustar a climatização sem sair do Android Auto ou do CarPlay.

[0.5.9 Beta 2](CHANGELOG.md#059-beta2-fork-infectedm) · Botões e cores uniformizados, comandos de condução mais legíveis e leitor adaptável na barra inferior.

[0.5.9 Beta 1](CHANGELOG.md#059-beta1-fork-infectedm) · Canal beta opcional, controlo do A/C ao ajustar a temperatura e correções nos perfis, na carga e na multimédia.

[0.5.8](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/tag/v0.5.8) · O gestor de ficheiros e o Task Manager voltam a aparecer na gaveta de aplicações.

[0.5.7](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/tag/v0.5.7) · Cockpit panorâmico com meteorologia e fluxo de regeneração. Faixa de navegação experimental, Android Auto em ecrã inteiro e rádio compacto com favoritas em baixo.

A [0.5.6](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/tag/v0.5.6) remove a integração da loja e atualiza os comandos ACC/TJA com base nas versões 0.7.4 e 0.7.5 de Ernesto Micco. A resposta do veículo ainda precisa de validação no MG4.

A [0.5.5](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases/tag/v0.5.5) introduz o cockpit adaptativo, o tema diurno de alto contraste, a barra personalizável e os novos ecrãs de aplicações, rádio, climatização e energia.

[Histórico desde a 0.1.0](CHANGELOG.md) · [Todas as releases](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases) · [Arquivo de APKs](releases/)
