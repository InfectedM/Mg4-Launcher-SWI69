# Histórico de versões do MG4 Launcher SWI69

[Voltar ao guia](README.md) · [Releases no GitHub](https://github.com/InfectedM/Mg4-Launcher-SWI69/releases)

Cada entrada descreve a versão indicada. Os menus e comandos de versões antigas podem ter mudado.

## 0.6.0-beta.5 (fork InfectedM)

O cartão multimédia deixa de tapar a paisagem do launcher. O resto é igual à Beta 4.

- **Cartão transparente** · O céu, o sol e as montanhas continuam por trás do leitor, com um véu leve para o texto se ler. Substitui o fundo com as cores da capa da Beta 4, que escondia a paisagem. A capa aparece só na imagem do álbum.
- **Leitura** · A chuva, a neve e as estrelas não passam por dentro do cartão. O contraste do texto foi medido com todos os estados do tempo e várias alturas do sol, nos temas de dia e de noite.
- **Botões** · Anterior, seguinte, FM/DAB e as favoritas do rádio continuam em vidro fosco.

A compilação 74 foi testada fora do carro e no emulador, com música simulada. Falta validar no MG4 a leitura do cartão com sol e o que já estava pendente da Beta 3: o fecho dos vidros, o desembaciamento rápido e as barras durante as chamadas.

## 0.6.0-beta.4 (fork InfectedM)

Efeito de vidro no cartão multimédia. O resto é igual à Beta 3.

- **Fundo** · As cores da capa passam muito mais, também por trás do texto, com uma luz suave na parte de cima. O launcher limita o brilho do fundo à noite e o escuro de dia, para o texto continuar legível com qualquer capa.
- **Botões** · Anterior, seguinte, FM/DAB e as favoritas do rádio passam a vidro fosco. O botão de reprodução mantém a cor cheia.
- **Cantos** · Ao mudar de música, a capa anterior já não deixa um fio claro nos cantos do cartão.

A compilação 73 foi testada fora do carro e no emulador, com capas simuladas. Falta validar no MG4 a leitura do cartão com sol e o que já estava pendente da Beta 3: o fecho dos vidros, o desembaciamento rápido e as barras durante as chamadas.

## 0.6.0-beta.3 (fork InfectedM)

Correções de segurança encontradas numa revisão geral do código.

- **Vidros** · Um sinal atrasado do carro, ou uma leitura antiga depois de o sistema dormir, já não inicia o fecho horas depois. A contagem é cancelada se o carro voltar a READY. No modo Pulso, o fecho para se o vidro do condutor estiver a abrir, também em «Fechar agora».
- **Falhas repetidas** · A proteção passa a contar as falhas durante o arranque. Depois de três em três minutos, o ecrã inicial da MG volta a ser o principal e o launcher deixa de se abrir sozinho. Volta ao normal com 10 minutos sem falhas ou ao ligar de novo **Usar como início predefinido** ou o arranque seguro.
- **Câmara e outras aplicações** · Ao ligar o carro, no fim do modo oficina ou com uma aplicação no painel, o launcher já não se abre por cima da câmara de marcha-atrás. Também não tapa uma aplicação que abriste depois do ecrã inicial, nem quando reinicia a meio da viagem; nesse caso, os vidros, a câmara e o brilho automático continuam a funcionar por trás.
- **Desembaciamento rápido** · Deixa de ficar ativo de uma viagem para a outra. No fim, não altera a ventilação, a direção do ar ou o AUTO que tenhas mudado, e aplica o que o perfil de arranque pedia. O teste automático da climatização não começa enquanto estiver ligado.
- **Perfis automáticos** · O LKA, o pedal de travão e os ajustes do modo Custom que mudares à mão depois de ligar o carro ficam como os deixaste. Um perfil escolhido por ti continua a aplicar tudo.
- **Chamadas** · As barras da MG deixam de tapar o launcher, o Android Auto e o CarPlay enquanto estás ao telefone. O cartão da chamada continua visível. Usa uma definição do Android só para a app de telefone da MG, que é retirada no modo oficina, ao desligar **Usar como início predefinido** e ao desinstalar pelo launcher. Para voltar a ver as barras, desliga **Definições → Início e apps → Ecrã inteiro durante chamadas**.

A compilação 72 foi testada fora do carro e no emulador. Falta validar no MG4 o fecho dos vidros, o desembaciamento rápido e as barras durante as chamadas.

## 0.6.0-beta.2 (fork InfectedM)

- **Fecho automático dos vidros** · Uma leitura falhada do carro ao desligar já não anula o fecho. O launcher espera até 3 s por uma resposta e só fecha com uma leitura recente que confirme o P. Durante o fecho, sair de P ou voltar a READY para logo os vidros.
- **Quando fecha** · A contagem começa quando o carro sai de READY em P: ao abrir a porta do condutor ou ao desligar o carro. A opção «quando a porta fecha» foi retirada, porque o sinal que se julgava ser da porta é o do READY, como descobriu o [MG4Control](https://github.com/SliDeeN/MG4Control).
- **Sistema acordado** · O launcher mantém o sistema acordado durante a contagem e o fecho, com um limite de tempo.
- **Modo Auto** · Nos carros em que só o vidro do condutor tem subida automática, os outros três usam Pulso.
- **Diagnóstico** · O registo guarda a posição dos vidros antes e depois do fecho e o motivo de cada cancelamento.

A compilação 71 passou nos testes fora do carro. Falta validar o fecho no MG4.

## 0.6.0-beta.1 (fork InfectedM)

- **Brilho automático** · As definições rápidas têm um botão **Auto** ao lado do brilho, desligado de origem. O launcher estima a luz exterior pela altura do sol, pelas nuvens e pelos mínimos, porque o sensor de luz do SWI69 não dá uma leitura útil.
- **Correções** · Em Auto, mover o cursor ensina ao launcher o brilho que preferes para a luz desse momento. As outras alturas do dia mantêm-se.
- **Com outras aplicações** · O ajuste continua com o Android Auto ou outra aplicação à frente. Sem internet, usa só o sol e os mínimos.
- **Cartão multimédia** · O rebordo claro desaparece. A capa do álbum, desfocada, ocupa todo o painel e desvanece por trás do texto. A capa nítida fica maior no Android Auto e no Bluetooth.

A compilação 70 foi testada no emulador. Falta validar no MG4 a leitura dos mínimos: só conta depois de o carro os indicar desligados durante um minuto, com o sol alto. A ideia do brilho estimado vem do [MG4Dash](https://github.com/Skittle6938/MG4Dash) de Skittle6938.

## 0.5.9 (fork InfectedM)

Reúne as nove betas da 0.5.9, com o mesmo código da Beta 9. As principais novidades desde a 0.5.8:

- **Definições rápidas** · Um botão no canto inferior direito dá acesso ao brilho, ao Bluetooth e ao Wi-Fi. O ecrã desligado, as portas e o ESC aparecem se o carro responder a essas funções.
- **Ao ligar** · O modo de condução e a regeneração são aplicados logo que o carro fica em READY em P.
- **Climatização durante o Android Auto e o CarPlay** · Um gesto opcional a partir do topo abre a temperatura, a ventilação e o A/C sobre a projeção.
- **Manter o A/C desligado** · Opção para o carro não ligar o A/C ao ajustar a temperatura.
- **Nevoeiro traseiro** · O botão da barra comanda a luz traseira. O dos faróis dianteiros só aparece nos carros que os têm.
- **Climatização, Rádio e Energia** · Usam os mesmos controlos, cores e resposta ao toque do cockpit.
- **Versões beta** · Canal opcional em **Definições → Sistema → Atualizações**, desligado de origem.

O painel, o ecrã desligado, as portas, o ESC e o nevoeiro foram testados num MG4 com a Beta 9. As [indicações do Android Auto](README.md#android-auto-e-carplay) continuam limitadas. O detalhe está nas entradas das betas.

## 0.5.9-beta.9 (fork InfectedM)

- **Definições rápidas** · O painel ganha o ecrã desligado, o fecho das portas e o ESC. Cada botão só aparece se o carro responder a essa função.
- **Ecrã desligado** · Só em P e com o carro parado. O ecrã volta a ligar com um toque, uma tecla, ao sair de P ou quando outra aplicação passa para a frente.
- **Portas e ESC** · Destrancar as portas exige o carro parado em P. Desligar o ESC pede confirmação. O launcher relê o estado e avisa se o carro não confirmar a alteração.
- **Nevoeiro** · O botão da barra passa a ser o do nevoeiro traseiro. O anterior era o dos faróis dianteiros, mostrado por engano em carros que não os têm. Se a luz não acender, um aviso lembra que é preciso ter as luzes em Auto ou médios. O nevoeiro sai das definições rápidas.
- **Volumes** · Os controlos de multimédia e do telefone saíram do painel, porque não tinham efeito no MG4. Usa os botões do carro.
- **Tecla Início** · Passa a fechar também os painéis Conforto e Assistência, as listas e as confirmações.

A compilação 68 foi testada no emulador com respostas simuladas do carro. Falta validar no MG4 o ecrã desligado, as portas, o ESC e o nevoeiro. Os comandos destes três primeiros foram identificados pelo [MG4Dash](https://github.com/Skittle6938/MG4Dash) de Skittle6938.

## 0.5.9-beta.8 (fork InfectedM)

- **Definições rápidas** · O botão mantém-se no launcher com o Android Auto ou o CarPlay ligado. Na Beta 7 desaparecia assim que a projeção arrancava. Com a projeção em ecrã inteiro continua tapado.
- **Painel** · Fecha ao abrir outra aplicação em ecrã inteiro, para não ficar aberto no regresso ao launcher.

## 0.5.9-beta.7 (fork InfectedM)

- **Definições rápidas** · Um botão no canto inferior direito abre um painel com o brilho, o volume de multimédia, o volume do telefone, o Bluetooth e o Wi-Fi. O nevoeiro traseiro aparece quando o carro indica o seu estado. O painel fecha ao tocar fora, com a tecla Início ou após 15 segundos sem interação.
- **Confirmação** · Antes de desligar o Bluetooth ou o Wi-Fi com uma ligação ativa, o launcher pede confirmação.
- **Android Auto e CarPlay** · O botão das definições rápidas fica escondido enquanto uma destas projeções estiver ligada.
- **Barra inferior** · O leitor compacto saiu da barra, porque o painel multimédia já tem os mesmos comandos. Os favoritos do telemóvel e os atalhos de apps continuam disponíveis nesse espaço.
- **Regeneração** · Ao aplicar um nível diferente de One Pedal, o launcher desliga sempre primeiro o One Pedal nos carros que o têm, mesmo que a última leitura o indicasse desligado.
- **Diagnóstico** · O campo `quick.system` regista o brilho e os volumes lidos depois de cada ajuste.

A compilação 66 foi testada no emulador. Falta validar no MG4 o efeito do brilho e dos volumes. A falha na aplicação do modo de condução e da regeneração ao ligar continua em investigação: se acontecer, consulta **Definições → Ao ligar → Última aplicação**.

## 0.5.9-beta.6 (fork InfectedM)

- **Ao ligar** · Para aplicar o modo de condução e a regeneração antes de uma saída rápida de P, o launcher procura READY a cada 250 ms durante até 30 segundos. A leitura continua se outra aplicação ocupar o ecrã.
- **Perfis** · A leitura rápida exige um novo arranque, o carro em P antes de READY e pelo menos uma escolha de condução que já possa ser aplicada. Cada comando continua a exigir READY, P e velocidade inferior a 1 km/h.
- **Diagnóstico** · O campo `start.ready` regista a origem da primeira leitura de READY, a posição da caixa e a velocidade. O resultado continua disponível em **Definições → Ao ligar → Última aplicação**.

A compilação 65 foi testada com sinais simulados. Falta validar o arranque no MG4. Mantém-se a limitação das [indicações do Android Auto](README.md#android-auto-e-carplay).

## 0.5.9-beta.5 (fork InfectedM)

- **Ao ligar** · O launcher tenta aplicar o modo de condução e a regeneração logo que confirma READY em P, abaixo de 1 km/h. Antes, a espera de quatro segundos podia fazer com que o carro já tivesse saído de P quando chegava a altura de enviar os comandos.
- **Confirmação** · Ao fim de quatro segundos, o launcher lê os valores do carro. Se o carro tiver reposto os valores de origem, pode tentar de novo uma vez. Sair de P, iniciar a marcha ou escolher manualmente o modo, a regeneração ou o One Pedal cancela essa tentativa.
- **Perfis** · Se um perfil associado a um telemóvel puder alterar as escolhas de condução, o launcher aguarda a seleção do perfil. Mantêm-se as regras de arranque da climatização e do ACC/TJA.
- **Diagnóstico** · Em **Definições → Ao ligar → Última aplicação**, o motivo de bloqueio distingue uma posição diferente de P, uma leitura indisponível e um conflito entre os sensores.
- **Android Auto (compilação 64)** · O launcher volta a consultar a navegação depois de o telefone ligar e ao regressar ao cockpit. Procura indicações na sessão multimédia, no estado da reprodução e no serviço de projeção. O [diagnóstico de navegação](README.md#android-auto-e-carplay) distingue leituras e eventos sem registar ruas ou destinos.

Esta compilação substitui a primeira Beta 5 (63). Nas betas anteriores, toca em **Verificar** antes de [atualizar por Wi-Fi](README.md#atualizações). Quem já instalou a compilação 63 pode instalar o novo APK por cima. O arranque e a navegação foram testados com dados simulados. Falta a validação no MG4.

## 0.5.9-beta.4 (fork InfectedM)

- **Climatização** · A temperatura e a ventilação têm áreas de toque maiores. O aquecimento de cada banco e do volante aparece a laranja quando está ativo. O tablier desenhado ganhou contraste no modo diurno.
- **Definições do Clima** · Os atalhos laterais dão acesso a Ecrã, Climatização automática, Abertura da climatização e Ferramentas. A escolha entre gesto e botão flutuante fica visível ao abrir a secção de [Android Auto e CarPlay](README.md#android-auto-e-carplay).
- **Rádio** · O leitor usa os ícones de reprodução do cockpit. A estação atual fica em destaque na lista e nas favoritas. Mantêm-se a escala FM e os filtros de favoritas, FM e DAB.
- **Energia** · A coluna lateral destaca a secção aberta. O limite de carga fica acima da barra, separado da autonomia prevista. A potência e a hora prevista de fim de carga ficam ao lado do carro.
- **Dia e noite** · Os três ecrãs partilham as cores do cockpit, os interruptores, a resposta visual ao toque e o desenho dos botões de fechar.

Quem já tem a Beta 1, 2 ou 3 pode [atualizar por Wi-Fi](README.md#atualizações). As [capturas](README.md#climatização-e-energia) mostram dados simulados no emulador. Falta a validação no MG4.

## 0.5.9-beta.3 (fork InfectedM)

- **Climatização durante o Android Auto e o CarPlay** · O novo **Gesto superior** abre um painel de temperatura, ventilação e A/C sobre a projeção em ecrã inteiro. Respeita a opção **Manter o A/C desligado** ao ajustar a temperatura.
- **Acesso opcional** · Escolhe **Desligado**, **Botão flutuante** ou **Gesto superior** nas definições da climatização. A atualização mantém a escolha e a posição do botão.
- **Fecho do painel** · Toca em **×** ou fora do painel. Um toque no mapa chega à navegação. O painel também fecha após seis segundos sem interação e sai do ecrã durante chamadas, em marcha-atrás ou quando a câmara é ativada.

Quem já tem a Beta 1 ou a Beta 2 pode [atualizar por Wi-Fi](README.md#atualizações). O novo gesto foi testado no emulador com projeção e serviços do carro simulados. Falta a validação no MG4.

## 0.5.9-beta.2 (fork InfectedM)

- **Cockpit** · O modo de condução e a regeneração aparecem em maior destaque. Uma seta distingue os botões que abrem os painéis de Assistência e Conforto. Os atalhos Apps e Energia têm o ícone e o texto centrados em conjunto.
- **Dia e noite** · O rádio, as favoritas, as assistências e as definições usam a mesma cor de seleção. Os botões da gaveta de aplicações, dos diálogos e das listas têm um aspeto e uma resposta ao toque mais consistentes.
- **Barra inferior** · Os atalhos individuais dos bancos e do volante acendem a laranja com o aquecimento ligado. Os bancos mostram o nível selecionado. O leitor ajusta o espaço para o título e os botões de reprodução conforme os atalhos visíveis.
- **Volante à direita** · Os grupos da barra trocam de lado para aproximar a temperatura e o ventilador do condutor. As setas de ajuste mantêm o sentido e os comandos dos bancos mantêm a posição de cada banco.
- **Definições** · A cor do carro selecionada tem um contorno próprio. Os interruptores e o indicador de versão são mais legíveis nos dois temas.

Quem já tem a Beta 1 pode [ativar as versões beta e instalar por Wi-Fi](README.md#atualizações). A Beta 2 mantém a assinatura da Beta 1 e as preferências guardadas.

## 0.5.9-beta.1 (fork InfectedM)

- **Versões beta** · A opção **Definições → Sistema → Atualizações → Descarregar versões beta** vem desligada. Ao ativá-la, o launcher procura betas e descarrega por Wi-Fi o APK de uma nova versão de teste. A instalação requer confirmação com o carro em P. Desativar a opção elimina as betas em espera e mantém a versão instalada.
- **Manter o A/C desligado** · Nova opção em **Climatização → Definições → Climatização automática**. Se o carro ligar o A/C ao ajustar a temperatura, o launcher repõe o estado desligado após o último toque. O modo AUTO, o desembaciamento e as escolhas manuais têm prioridade.
- **Climatização ao ligar** · Retirada a predefinição de A/C para evitar comandos em duplicado. A temperatura, a ventilação, a direção do ar, o ECO e a recirculação mantêm as escolhas guardadas.
- **ACC/TJA e arranque** · O toque manual tem prioridade sobre o pedido automático ainda por enviar. Mudar o modo ou a regeneração para «Manter» cancela a repetição pendente. «Aplicar agora» continua a aplicar a climatização depois de escolhido um perfil manual.
- **Perfis e condução** · O regresso ao launcher deixa de repetir o perfil de arranque. Uma alteração ao perfil, à viagem ou à ligação do telefone invalida os pedidos anteriores. Os comandos que exigem confirmação de imobilidade passam a verificar a velocidade. A câmara acompanha a troca rápida de pisca e o fecho automático dos vidros respeita a intervenção manual.
- **Cockpit e energia** · Ao perder a ligação, o cockpit retira leituras antigas e fecha confirmações inválidas. Os atalhos de carga e V2L partilham as regras do ecrã Energia. A paragem aguarda a resposta da bateria e o agendamento exige a gravação completa do horário.
- **Carga programada** · É possível editar os dois horários com a programação desligada. A ativação confirma o intervalo escolhido na mesma ligação à bateria. O diagnóstico interrompe as escritas se perder a confirmação de que o cabo está desligado e avisa quando não consegue confirmar a reposição dos valores.
- **Climatização** · A barra e o ecrã completo usam os mesmos limites calibrados e recuperam o último nível manual ao sair de AUTO. Desligar cancela os pedidos de ventilação pendentes. A calibração requer uma leitura de velocidade válida.
- **Áudio e rádio** · A música pode retomar na viagem seguinte mesmo quando o ecrã se manteve ligado. Mudar de fonte cancela tentativas de reprodução anteriores. Favoritas com o mesmo nome distinguem-se pela frequência ou pelo serviço DAB. Se uma favorita DAB antiga for ambígua, o launcher pede uma nova seleção.
- **Android Auto** · O diagnóstico local indica se chegaram dados de navegação e por que motivo a faixa ficou oculta. A ausência de indicações do Google Maps e Waze continua por esclarecer no MG4.
- **Atualizações** · «Esperar pelo Wi-Fi» mantém o pedido quando o Android recria o ecrã. Uma falha numa das fontes de versões deixa de anular a outra resposta válida. O launcher verifica a retoma da transferência, o tamanho, o pacote, a versão e o SHA-256 quando fornecido. As condições para instalar voltam a ser verificadas antes da instalação.
- **Desempenho e testes** · O launcher reutiliza ligações e ícones, evita leituras e atualizações visuais repetidas e cancela reordenações interrompidas. A compilação local e a integração contínua verificam os testes de regressão e as falhas do D8.

## 0.5.8 (fork InfectedM)
- O gestor de ficheiros e o Task Manager voltam a aparecer em «Outras aplicações». O filtro oculta apenas os atalhos com o nome exato «ACTUALIZAR» ou «Atualizar».

## 0.5.7 (fork InfectedM)
- **Gaveta de aplicações** com a secção «Outras aplicações» no lugar de «Instaladas por si». Os atalhos «ACTUALIZAR», «Gerenciador de arquivos» e «Task Manager» ficam ocultos pelo nome, sem desinstalar aplicações.
- **Multimédia no Android Auto e Bluetooth** com capa maior, fundo adaptado à capa, transição suave, artista e título separados e controlos centrados. A barra permite mudar de posição se a sessão aceitar o comando. Sem capa, aparece um disco de vinil.
- **Cockpit panorâmico** com luz e meteorologia dinâmicas, mais espaço para o carro e pressões alinhadas com as rodas.
- **Regeneração** com fluxo turquesa das rodas para a bateria. A intensidade acompanha a potência instantânea. A imagem também mostra os faróis de nevoeiro e a ficha quando o cabo está ligado em P e a animação de carga está oculta.
- **Navegação** acima do carro com distância, próxima rua e hora de chegada, conforme os dados disponíveis.
- **Android Auto** abre em ecrã inteiro pela coluna lateral ou pela barra inferior. Mantém premido o botão lateral para selecionar apenas o áudio. O CarPlay mantém a opção de projeção no painel.
- **Rádio** com favoritas na fila inferior e sem a lista duplicada. Toca na frequência para abrir a lista completa.

A atualização da 0.5.6 foi testada no emulador Android 9. Os testes de regeneração e de ACC/TJA passaram. A leitura da potência de regeneração e as indicações enviadas pelo telemóvel ainda precisam de validação no MG4.

## 0.5.6 (fork InfectedM)
- **ACC/TJA** pode ser alterado em andamento pelo botão ou por um perfil manual. O launcher bloqueia o comando em marcha-atrás e quando não consegue identificar a marcha. Confirma o resultado após um segundo e ignora toques repetidos durante esse intervalo.
- **Perfis** permitem alterar apenas o ACC/TJA em andamento. Para aplicar as restantes opções, volta a selecionar o perfil com o carro parado. O ACC/TJA do perfil de arranque aguarda READY, P e velocidade inferior a 1 km/h. Uma seleção manual cancela a alteração pendente. O Bluetooth mantém as assistências.
- **MG4 Store** removida do launcher, incluindo instalação automática, reinstalação e atalhos. Se já estiver instalada separadamente, permanece no Android.

A lógica passou 34 verificações e a atualização foi testada no emulador. A resposta do ACC/TJA ainda precisa de validação no MG4.

## 0.5.5 (fork InfectedM)
- **Cockpit** com mais contraste de dia e informação adaptada à condução, ao estacionamento e ao carregamento.
- **Condução e conforto** na coluna lateral, com acesso às assistências e ao aquecimento dos bancos e do volante.
- **Barra inferior personalizável** com até cinco atalhos, ordenação por arrasto e três tamanhos em Definições → Barra e botões.
- **Rádio, gaveta de aplicações, climatização e energia** com o novo desenho do cockpit.
- **Android Auto e CarPlay** no painel em sistemas compatíveis. Um toque no botão lateral alterna com a multimédia. Mantém premido para abrir em ecrã inteiro. A indicação de navegação e a hora de chegada dependem dos dados enviados pelo telemóvel.

## 0.5.4 (fork InfectedM)
- **Logótipos com os dados do carro**: «Verificar» nas definições do ecrã de rádio pergunta agora «Transferir agora /
  Esperar pelo Wi-Fi». Antes, com o ecrã de rádio aberto, ninguém perguntava e o pacote ficava à espera do Wi-Fi sem
  aviso (era por isso que o logótipo da Antena 3 não aparecia).
- As definições dos logótipos mostram a **versão do pacote** instalado (ex.: PT v3).
- Janela **Novidades** da 0.5.4.

## 0.5.3 (fork InfectedM)
- **Rádio: nome para estações sem RDS**: quando a estação FM não envia o nome, toca no quadrado (ou toque longo numa
  estação da lista ou da faixa de baixo) e escreve-o; fica guardado para essa frequência e o logótipo passa a
  aparecer, também no ecrã inicial e nos favoritos. Vazio remove-o; não abre em andamento.
- **Logótipos de Portugal** (pacote 3): Rádio Maria («RMARIA P») e nomes RDS abreviados (RENASCEN, COMERCIA,
  OBSERVAD, TSF, OXIGENIO, CIDADE).
- Janela **Novidades** da 0.5.3.

## 0.5.2 (fork InfectedM)
- **Ecrã de rádio redesenhado** ao estilo do launcher: logótipo grande num cartão com luz suave na cor da estação,
  frequência em vez de iniciais quando não há logótipo, nome e texto RDS, controlos redondos, indicador No ar / Em
  pausa, escala da banda FM com a estação marcada, lista com logótipos e a estação a tocar destacada.
- **Nomes FM**: o texto «FM 100.40» (sem RDS) deixa de ser gravado como nome e de passar para outras frequências; o
  nome RDS do sintonizador tem prioridade; um nome só é gravado depois de 3 s estável; listas antigas limpas ao arrancar.
- **Logótipos de Portugal** (pacote 2): Antena 1, 2 e 3, Antena 1 Fado, RDP Internacional e Estação Diária corrigidos
  (apontavam para a Beat FM); a ferramenta dos pacotes deixa de juntar logótipos diferentes.
- Janela **Novidades** da 0.5.2.

## 0.5.1 (fork InfectedM)
**MG4 Energia** e **MG4 Radio**, de Ernesto Micco, passam a estar incluídas no launcher (como o MG4 Clima na 0.4.12);
sem envio de registos nem atualizadores próprios.
- **Ecrã de energia**: carregamento (limite, corrente AC, iniciar/parar, curva DC ou animação), programação (horários,
  até ao limite, aquecimento da bateria), consumos, V2L (só se o carro o tiver), estatísticas (kWh AC/DC por dia e
  semana, últimos carregamentos, curvas DC, exportação CSV para Download) e definições. Os comandos voltam a ler o
  estado antes de enviar (P, carro ligado, valores aceites) e confirmam a mudança; iniciar/parar e V2L pedem
  confirmação. Autoverificação só de leitura na primeira abertura.
- Toque no carro / V2L e o atalho Energia abrem o ecrã de energia no separador certo.
- **Ecrã de rádio**: FM/DAB com logótipo e género, favoritos ou mais ouvidas, lista com filtros e estrelas, pesquisa FM
  com confirmação, definições (bloqueadas em andamento). A tecla Rádio abre-o.
- As apps Energia e rádio originais são substituídas pelos ecrãs incluídos (mesmo serviço de acessibilidade do clima,
  com proteção contra ciclos); ao fechar volta-se à app de onde se veio.
- As apps separadas MG4 Clima, MG4 Radio e MG4 Energia são desinstaladas ao arrancar; favoritos e lista DAB da pasta
  comum antiga importados uma vez.
- Guardar registo com secções RÁDIO e ENERGIA; verificação de funções com itens de rádio e energia.
- Janela **Novidades** da 0.5.1.

## 0.5.0 (fork InfectedM)
Novidades do launcher original (0.4.5 → 0.7.0) trazidas para o fork, adaptadas e revistas; sem envio de registos.
- **Multimédia**: a última fonte retoma uma vez por viagem e só com o carro ligado (a tecla Home, o tema ou acordar o
  ecrã já não ligam o rádio nem mudam de estação); nunca por cima do CarPlay/Android Auto (espera até 90 s pelo
  telemóvel); lista e pesquisa FM corrigidas; nomes RDS ilegíveis corrigidos; nova fonte **App a tocar** (Spotify…);
  título e artista do Android Auto/CarPlay; teclas 299/300 do volante.
- **Sistema**: sem crash antes do desbloqueio; barras certas durante chamadas; sem "Sempre / Só desta vez";
  atualizações e pacotes logo com Wi-Fi e, com os dados do carro, só depois de perguntar (retomam onde pararam).
- **Quadro do carro**: **meteo** ao lado da temperatura (Open-Meteo só com a posição arredondada; gelo e calor pelo
  sensor do carro); ícone do **carregamento sem fios**; **consumo instantâneo**; **luzes, piscas e pneus** na figura;
  quadro escondível (relógio, mapa, multimédia ou favoritos no lugar); **botões de carregamento** à escolha (até 5,
  com ordem); animação de carregamento mais fiel e **Simular carregamento**; **Desligar o carro** (só em P e parado).
- **Condução**: **câmara dos piscas** no quadro (MG4 Vista / MG4 360); aquecimento da bateria confirmado e a vermelho;
  escolher os botões do grupo Condução; **perfis de condução** (até 5: modo incluindo Custom, regeneração, pedal, LKA,
  ACC/TJA), à mão, ao ligar ou com um telemóvel associado (nesse caso o LKA e o ACC não mudam);
  **desembaciamento rápido**.
- **Android Auto / CarPlay no quadro da direita** (opção, desligada): o botão de navegação alterna entre Multimédia e
  a projeção; navegador no quadro; app CarPlay/AA entre os navegadores.
- **Marcha-atrás**: câmara original de reserva se nenhuma aparecer em 1,5 s, regresso ao CarPlay/AA depois; tecla
  **360 automática** (prefere o MG4 Vista) que abre mesmo a app escolhida.
- **Rádio e aspeto**: pasta comum com a **MG4 Radio** (logótipos, favoritos, lista DAB; validados ao ler); tecla
  Rádio abre a MG4 Radio quando está ativa; cor do carro partilhada; tema pelo sol (também em túneis) seguido por
  todo o sistema; **ícone novo**; **apps rápidas** (0 a 3).
- **Diagnóstico**: **caixa negra só local** (entra no "Guardar registo"), diagnóstico completo automático uma vez por
  versão, mais linhas na verificação de funções; **Debug ADB** (só com a app MG4 ADB verdadeira, desligado).
- Janela **Novidades** da 0.5.0.

## 0.4.16 (fork InfectedM)
- **Ao ligar**, clima corrigido: o A/C podia ficar ligado com "Desligado" escolhido e a recirculação dava a volta
  completa. Depois de cada botão espera até o carro mostrar a mudança; A/C no fim; verificação 3 s depois; a linha
  **Última aplicação** mostra os passos feitos.
- Janela **Novidades** da 0.4.16.

## 0.4.15 (fork InfectedM)
- A **roda dentada** da barra abre as **definições do launcher**; as definições do carro ficam no separador Apps (agora
  com o nome "Definições do carro").
- **Ao ligar**: nova opção **Direção do ar** (cara, pés, para-brisas e combinações).
- Janela **Novidades** da 0.4.15.

## 0.4.14 (fork InfectedM)
- **Sem separador Mapa**: no SWI69 só tinha um atalho para o Android Auto/CarPlay. No lugar da pastilha
  [Mapa | Multimédia] há um **botão de navegação**: escondido sem telemóvel, **Android Auto** / **CarPlay** com o
  telemóvel ligado e a **próxima manobra** (distância e rua) durante a navegação. O quadro fica sempre em Multimédia.
- **Ao ligar** (nova secção das definições, baseada no [MG4Control](https://github.com/SliDeeN/MG4Control) de SliDeeN):
  modo de condução, regeneração de travagem e climatização (ligada/desligada, temperatura, AUTO com intensidade ou
  ventilador manual, A/C, ECO, recirculação) aplicados uma vez por arranque; cada item pode ficar em "Não mexer";
  **Aplicar agora** e linha **Última aplicação**. Vem desligado.
- **Grupo Condução**: botões novos de **modo de condução** (Eco → Normal → Sport) e **regeneração** (Baixa → Média →
  Alta → Adaptativa), só se o carro os deixar ler. O registo ganha a linha `drive.state` com os valores do carro.
- Janela **Novidades** da 0.4.14.

## 0.4.13 (fork InfectedM)
- **Clima com o Android Auto/CarPlay**: a zona invisível no meio da barra de cima passa a ser um **botão redondo
  flutuante** que abre o clima. Pode ser arrastado para onde não tape botões do Waze ou do Maps; a posição fica
  guardada (começa do lado do condutor).
- **Ecrã de clima**: o botão de fechar passa para o lado do condutor (no sítio do antigo botão de ligar, maior); o
  botão de ligar/desligar foi retirado, porque o carro tem o botão físico. A roda dentada fica no canto do passageiro.
- Versão `A9_Hvac_V1.0.1.87` da app de climatização original junta-se às versões conhecidas (não pede verificação).
- Janela **Novidades** da 0.4.13.

## 0.4.12 (fork InfectedM)
- **Ecrã de clima integrado** (vindo do [MG4 Clima](https://github.com/ernestomicco2026-cell/HVAC-Clima-MG4) 1.4.5,
  só a parte da SWI69): o ecrã em estilo Tesla abre no botão da climatização e, quando a app de climatização original
  abre (tecla física, barra do sistema), aparece por cima dela. Inclui a janela pronta contra o "piscar" da original,
  o fecho do menu que o sistema abre ao ligar o clima, o fecho com deslize, o fecho automático, os comandos do joystick
  do volante (com a prova de teclas), a zona e o painel por cima do Android Auto/CarPlay, o regresso ao Android
  Auto/CarPlay ao fechar, a verificação de uma versão nova da app de climatização, o teste automático e o modo oficina.
  As definições estão na roda dentada do próprio ecrã; o lado de condução vem das definições do launcher.
- O estado e os eventos do clima entram no **Guardar registo** do launcher (secção `CLIMATE SCREEN`); nada é enviado.
- Se a app **MG4 Clima** separada estiver instalada, é **desinstalada sozinha** no primeiro arranque (as duas a
  substituir o clima ao mesmo tempo dariam conflito). As versões verificadas e o intervalo de temperatura medido
  voltam a ser medidos pela verificação.
- Janela **Novidades** da 0.4.12.

## 0.4.11 (fork InfectedM)
- **Fork independente**: deixa de haver ligação ao repositório original (os créditos mantêm-se em "Sobre este fork").
  O código de envio de registos foi removido por completo.
- **Código em inglês**: comentários, nomes, recursos, scripts em `tools/` (`logos_*.py`, `car_from_render.py`) e o
  registo de diagnóstico (chaves como `startup.homeResumed`, `carplay.device`, `windows.control`).
- **Definições migradas automaticamente** para os novos nomes internos no primeiro arranque (nada se perde).
- **Ficheiros e pastas com nomes em inglês**: no repositório `logos/` (com `index.json` e `summary.md`), `animations/`
  (`animation-<cor>.zip`, clips `charge-<cor>-day|night-plugin|loop|done|unplug.mp4`), `releases/animations.json` e
  `releases/notices.json`; no carro/pen `MG4Launcher/logos` (a pasta antiga `MG4Launcher/loghi` continua a ser lida),
  `MG4Launcher/logs` para os registos guardados e `diagnostics.txt`. A animação de carregamento é transferida e
  preparada de novo uma vez (a pasta antiga é apagada); os pacotes de logótipos instalados mantêm-se.
  `releases/latest.json` não muda.
- Janela **Novidades** da 0.4.11.

## 0.4.10 (fork InfectedM)
- **Registo para as quedas do Android Auto**: "Guardar registo" ganha a secção *ANDROID AUTO / CARPLAY / USB
  (sistema)* com as linhas do sistema dos processos da AllGo, do USB, do áudio e dos processos terminados (até 800 linhas).
- O launcher passa a pedir `READ_LOGS`: antes a secção dos crashes recentes ficava sempre "nessuno".
- Janela **Novidades** da 0.4.10.

## 0.4.9 (fork InfectedM)
- **Vidros no SWI69 sem a função antiga**: em alguns firmwares o `CarVehicleSettingClient` já não tem
  `setVehicleWindowStatus(int,int)` (o estado ficava em "à espera do carro"). Agora os vidros passam a ser comandados
  pelas propriedades do CarService (`VEHICLE_DRIVERWINDOW`…), como no [MG4Control](https://github.com/SliDeeN/MG4Control)
  de SliDeeN. Só o vidro do condutor tem subida automática e sensor de posição; nos outros usa-se o modo Pulso.
- Estado mais claro ("não suportado por este firmware") e diagnóstica `vidros.carapi.metodos` com as funções do firmware.
- Janela **Novidades** da 0.4.9.

## 0.4.8 (fork InfectedM)
- **Barra de baixo mais perto do condutor**: nevoeiro e atalhos (telefone, rádio, 360°, definições, CarPlay/Android
  Auto) passam para o centro, logo a seguir ao clima; o mini-player (ou os favoritos/atalhos que o substituem) vai
  para a direita. Com guia à direita a barra continua espelhada.
- **Atalhos mais espaçados** (tamanho Normal, botões agrupados): botões do meio mais largos e afastados (menos toques
  no botão do lado), mini-player mais estreito e divisórias entre secções mais visíveis.
- Janela **Novidades** da 0.4.8.

## 0.4.7 (fork InfectedM)
- **Vidros mais leves**: com o fecho automático desligado (por omissão) o launcher já não lê o estado do carro em
  segundo plano (antes: 8–10 chamadas por segundo, sempre); ligado, o ritmo adapta-se (0,5 s só durante a contagem,
  2 s em READY, 5 s parado) e a porta continua a chegar na hora.
- **MG4 Store opcional**: o `build.sh` compila sem `tools/MG4Store.apk` e o botão "Instalar MG4 Store" só aparece
  quando o APK traz o Store.
- Os textos novos (Vidros, bateria, novidades) passam para o gerador `tools/i18n.py` / `tools/i18n_pl.py`.
- **Menos memória** (cerca de 8–12 MB a menos no total, sem mudar o aspeto):
  - logótipos de rádio: listas e favoritos usam miniaturas de 96 px e as caches passam a ter limite (antes todos a
    192 px, sem limite e para sempre); imagens grandes (pasta do utilizador, favicons, arte DAB) descodificadas já
    reduzidas;
  - capa da música e logótipo DAB: deixam de ser pedidos e recriados a cada segundo (passam a vir só quando mudam);
  - tejadilho preto e luzes do carro: recortes de poucos KB em vez de telas inteiras de 958×368 (~2,5 MB fixos a menos),
    imagem igual;
  - animação de carregamento: fotogramas guardados a 902×275 em vez de 1312×400 (o tamanho em que aparecem no ecrã):
    ~3 MB a menos durante a animação, metade do trabalho de descodificação e 18 MB em disco em vez de ~30 MB por cor
    (os fotogramas antigos são apagados e refeitos sozinhos uma vez).
- **Downloads a partir do fork**: as animações de carregamento e os pacotes de logótipos passam a ser descarregados
  deste repositório (antes vinham do repositório original). Os ficheiros e os SHA-256 são os mesmos.
- **Aspeto e toque**:
  - tema de dia: aviso de pressão baixa dos pneus, nevoeiro traseiro e dianteiro ligados e aquecimento com cores
    legíveis (antes com contraste de 1,6–2,3:1; o nevoeiro traseiro ligado tem agora fundo âmbar claro);
  - zonas de toque maiores sem mudar o desenho: botão "Procurar" do rádio, play/seguinte do mini-leitor (altura toda
    da barra) e separadores Mapa/Media;
  - definições: a linha inteira liga/desliga o interruptor, o estado desligado tem contorno e a bola desliza;
    esbatimento nas bordas do menu e do conteúdo (mostra que há mais secções) e o menu abre já na secção escolhida;
  - pop-ups Clima/Conforto/Condução e diálogos com transição suave (150 ms), sem aceitar um segundo toque enquanto
    fecham.
- Janela **Novidades** da 0.4.7.

## 0.4.6 (fork InfectedM)
- **Vidros** (novo, baseado no [WinClose](https://github.com/Skittle6938/winclose) de Skittle6938): nova secção
  Definições → Vidros com fecho automático ao sair do carro (velocidade 5–40 km/h ou tempo 1–15 min para armar; contagem
  ao abrir ou ao fechar a porta do condutor; atraso 0–30 s; bip com volume; modo Auto / Pulso / Desligado por vidro) e
  botão **Fechar os vidros agora**. Funciona também com o launcher em segundo plano. Vem desligado.
- **Aquecimento inteligente da bateria** (novo, baseado no [MG4Control](https://github.com/SliDeeN/MG4Control) de
  SliDeeN): botão no grupo Condução da barra, com aviso ao ligar (não se desliga sozinho).
- **Atalho Definições do launcher** no separador Apps (secção Carro).
- **Atualizações** passam a vir deste fork (InfectedM/Mg4-Launcher-SWI69).
- Segurança: o código das bibliotecas SAIC usadas pelos Vidros só é carregado a partir de apps de sistema do carro.
- Textos novos nos 8 idiomas. Esta versão não inclui o MG4 Store integrado.
- **Envio de registos desligado de forma permanente**: nada é enviado para nenhum servidor (a opção e o botão "Enviar
  registo" foram retirados; registos que tenham ficado em fila de uma versão anterior são apagados).
- **Guardar registo** em pastas visíveis: `Download/MG4Launcher/` na memória do carro e `MG4Launcher/registos/` na raiz da
  pen USB (antes ficava em `Android/data/…`, que o gestor de ficheiros do carro não mostra).
- Janela **Novidades** da 0.4.6 com as novidades reais (mostrava uma lista antiga).

## 0.4.5
- **Animação de carregamento**: agora arranca também com o ecrã ligado e o carro estacionado em P. A versão 0.4.4
  confundia a ignição ligada com READY e mantinha-a sempre parada. O READY passa a ser lido do seu sinal real
  (SENSOR_EPTRDY): a animação só para em READY, em andamento ou numa mudança diferente de P.
- **Cabo ligado**: se a tomada disser "desligado" mas o estado de carregamento disser "cabo ligado", o cabo conta como
  ligado (a discordância vai para o registo).
- Verificação de funções: novo teste "READY lido". Textos verificados nos 8 idiomas.

## 0.4.4
- **Desinstalação segura**: "Desinstalar" volta a ligar o ecrã inicial MG original, confirma que está mesmo ativo e só
  então remove o launcher; enquanto a confirmação está no ecrã, o launcher deixa de o voltar a desligar. Abrir as
  definições Android também volta a ligar antecipadamente o ecrã inicial MG. Se já estiveres preso em "Smartphone
  starting", a pequena app **MG4 Ripristino Home** (link no topo desta página) funciona em todas as versões.
- **Tema dia/noite em todo o sistema**: o launcher decide-o (escolha manual, faróis, nascer/pôr do sol) e escreve-o no
  sistema como fazem as apps MG (SKIN_THEME_CONFIG), por isso a Climatização, as apps MG e o painel deslizante seguem-no
  sozinhos.
- **Novo ecrã inicial**, igual ao da versão SWI68: Mapa/Multimédia em baixo antes dos favoritos, FM/DAB por baixo de
  Rádio, botões das fontes maiores; CarPlay e Android Auto só na barra inferior, com o seu ícone original.
- **Lista de estações** mais fácil de ler e mais acima; o rádio não partilha a sua lista completa, por isso o launcher
  constrói-a a partir das estações FM e DAB que ouves e das pesquisas; se estiver vazia, mostra os favoritos.
- **Carro desenhado a partir do modelo 3D** e **animação de carregamento** quando ligas o cabo (a ligar, a carregar,
  carga completa, a desligar). O pacote da cor escolhida transfere-se sozinho; pode ser desligado nas definições.
- **MG4 Store incluída**: no primeiro arranque instala-se sozinha se faltar, depois atualiza-se por si.
- **Escolha das fontes de áudio** e **escolha da app de navegação** (também Google Maps, Waze, ABRP...).
- **Rádio ao arrancar** mais fiável: espera até o sintonizador estar pronto (até cerca de um minuto).
- **Regresso após a marcha-atrás**: volta à janela que já estava aberta, sem abrir outros launchers nem reiniciar apps
  (issue #2).
- **Definições**: mudar uma opção mantém a página onde estava, mesmo após uma pausa longa.
- **Desinstalar apps**: toque longo no ícone de uma app que instalaste → "Desinstalar", com confirmação.
- **Animação de carregamento**: se o pacote mudar no GitHub, volta a ser transferido sozinho (verificado a cada 12 horas).
- Verificação de funções com os novos testes "tema do sistema", "faróis" e "animação de carregamento".
- A opção "Ordem em cima" da 0.4.3 deixou de ser necessária e foi removida.

## 0.4.3
- **Tema dia/noite**: se o carro continuar a dizer "dia" ou "noite" durante 12 horas em contradição com a posição do sol,
  o launcher deixa de o seguir e usa os faróis, depois o nascer e o pôr do sol. A escolha manual continua a ter prioridade.
- **Segunda porta USB**: USB 1 e USB 2 são fontes separadas. Com a USB 2 a tocar, os botões seguinte/anterior do volante
  mudam de faixa mesmo quando a música foi iniciada a partir da app Multimédia original.
- **Bluetooth ao arrancar**: o launcher espera que o telemóvel volte a ligar-se (até 30 segundos) antes de iniciar a música.
- **Lista de estações**: atualiza-se quando voltas ao ecrã inicial e quando a app Rádio termina uma pesquisa; se estiver
  vazia, mostra os favoritos.
- **Painel por baixo da estação**: escolhe música (como antes), favoritos do telemóvel (até 6, chamada com um toque) ou
  atalhos de apps.
- **Ordem em cima**: nova opção em Início, "Fontes, depois Mapa/Multimédia" ou "Mapa/Multimédia, depois Fontes".
- **FM/DAB**: o seletor volta a estar ao lado dos comandos, maior.
- **Temperatura interior**: Automático/Mostrar/Esconder; se o carro não a fornecer, a opção esconde-se sozinha.
- **Verificação de funções** em Definições › Sistema: verifica, só em leitura, o que funciona neste carro, com um botão
  "Enviar registo". Depois de cada atualização corre sozinha sem mostrar nada.
- **Estabilidade**: corrigido um crash quando uma app escolhida já não está instalada (botão em cima à direita e botão 360).

## 0.4.2
- **Tema dia/noite**: agora muda sozinho também no SWI69. Segue o carro quando o sistema muda mesmo de tema, caso
  contrário os faróis automáticos ou o nascer e o pôr do sol. Espera 60 segundos antes de mudar, para não piscar nos
  túneis. A escolha manual Dia/Noite mantém-se.
- **Botão de sistema do nevoeiro**: o canto superior esquerdo onde a SystemUI desenha a luz fica livre, medido a partir
  da janela real.
- **Marcha-atrás**: depois da marcha-atrás volta-se automaticamente ao CarPlay, Android Auto (também via box) ou à app
  anterior. Pode ser desligado em Início e apps.
- **Áudio**: ao arrancar retoma a última fonte usada. Rádio e Bluetooth arrancam de forma fiável, com novas tentativas
  automáticas; no Bluetooth funcionam reproduzir, pausa, seguinte e anterior, com título, artista e capa se o telemóvel
  os enviar.
- **Cartão Multimédia**: a escolha FM/DAB fica por baixo do botão Rádio e só aparece com o rádio.
- **Ecrã inicial**: temperatura exterior mais compacta à esquerda, temperatura interior de volta como opção ("--" se o
  carro não a fornecer), faróis no carro desenhado, pressão dos pneus maior, animação mais suave para o ecrã Apps.
- **Câmara 360**: todos os ícones passam a ser a etiqueta "360°"; o Vídeo USB tem um ícone de filme.
- **Novas definições**: bancos e volante aquecidos (Automático/Mostrar/Esconder, com os comandos da app de climatização
  original), limite de carga (Automático/Mostrar/Esconder), botão em cima à direita (CarPlay/Android Auto, uma app,
  nenhum).
- **Carregamento programado**: novo botão na barra de carregamento, com os mesmos comandos da gestão de carregamento da
  app Energia (desligado, de–até, até ao limite, alteração de horários). Só aparece se o carro o suportar.
- **Atualizações e avisos**: verificação automática, botão Atualizar também fora das definições, avisos remotos
  importantes.

## 0.4.1
- **Desbloquear a tomada de carregamento**: tal como a app original, o desbloqueio só é enviado quando a tomada está
  bloqueada; se já estiver desbloqueada, o botão diz isso e não envia nada.
- **Diagnóstico**: corrigida a linha sobre o botão de sistema do nevoeiro.

## 0.4.0
- **Desbloquear a tomada de carregamento**: novo botão sempre visível na barra de carregamento (com confirmação; mostra
  Bloqueada/Desbloqueada e explica porquê se o carro ainda não tiver comunicado o estado).
- **Botão Início do carro (a verificar no carro)**: o botão Início tocado a partir das definições do carro volta ao
  ecrã inicial.
- **Unidade de distância**: nova opção "Unidade de distância" (Automático/km/milhas); com o carro em milhas, a autonomia
  e as distâncias são convertidas automaticamente.
- **Botão Início**: com o launcher em primeiro plano, fecha agora todas as janelas abertas (Climatização, Conforto, apps,
  definições...).
- **Tema dia/noite**: a mudança automática segue o sinal do próprio carro; se acontecer enquanto o launcher não está em
  primeiro plano, é aplicada no regresso.
- **Logótipos de rádio (RDS/DAB)**: nova ordem de escolha: RDS/DAB → idioma e região coincidentes → fuso horário →
  só região (depois idioma, depois IT); uma escolha manual fica sempre por cima.
- **Android Auto/CarPlay**: botão "Abrir" muito maior, e o cartão inteiro passa a ser tocável para iniciar a projeção.
- **Botão 360**: nova definição para escolher o que o botão da câmara 360 abre (original, MG4 360 se instalado, outra
  app escolhida, ou escondido se o carro não tiver câmara 360).
- **Sem ligação**: pausa crescente entre tentativas (logótipos, atualizações, envio de registos) com uma única linha de
  diagnóstico "sem ligação"; menos entradas repetidas no registo quando o ecrã inicial aponta para a configuração
  inicial do Android.
- **Ícones da climatização**: novos ícones em estilo ISO na barra e nas janelas Climatização/Conforto (ícone de
  recirculação com o estado real: interior/automático/exterior), estado reconhecível num relance, medidas atualizadas
  para a barra normal e grande, de dia e de noite.
- **Definições**: reorganizadas em mais secções (como na versão SWI68): Carro, Início, Barra e botões, Logótipos,
  Aspeto, Início e apps, Sistema. As definições guardadas não se perdem; os itens indisponíveis neste carro escondem-se
  sozinhos.

## 0.3.11
- **Reinício do dongle CarPlay/AA**: os telemóveis ligados por cabo (iPhone, Android Auto) deixam de ser reiniciados. Só
  atua em dongles sem fios reconhecidos pelo nome (ex. smartlinkBox, OKBox, AAWireless, SmartBox, AutoKit) ou já vistos
  numa sessão com o nome do dongle; os dongles CarPlay que aparecem como iPhone são reconhecidos após a primeira sessão.
  Com um telemóvel ligado, a porta USB não é tocada. O registo mostra porque cada dispositivo foi excluído.
- **Velocidade**: o launcher atribui a si próprio a permissão de velocidade; se o carro não o permitir, a velocidade
  deixa de ser lida e isso é escrito no registo apenas uma vez.
- **Certificados**: adicionadas as raízes USERTrust ECC e Sectigo R46/E46 (além da USERTrust RSA) para logótipos,
  atualizações e envio de registos; o registo mostra a causa exata dos erros de ligação.
- **Configuração inicial do Android**: se o ecrã inicial for a configuração inicial do Android, o launcher reconhece-a,
  escreve o estado da configuração no registo e não a trata como o ecrã inicial MG.
- **Registos**: nada é enviado a partir de telemóveis, emuladores ou firmware não reconhecido.

## 0.3.10
- **Ecrã de apps**: tamanho separado para ícones e texto (maior), escolhido nas definições.
- **Dongle**: o registo indica se o dongle volta a aparecer após o reinício.
- **Certificados**: adicionada a raiz de segurança USERTrust RSA (Sectigo) para as ligações ao GitHub.

## 0.3.9
- **Arranque fiável**: o launcher torna-se o ecrã inicial do sistema e arranca sempre quando o carro liga e com o botão
  Início. Só o ecrã principal do ecrã inicial MG é desligado (o resto da app MG continua a funcionar); volta sozinho com
  o modo oficina, com o interruptor desligado, com "Desinstalar", ao abrir de propósito o ecrã inicial MG ou se o
  launcher fechar 3 vezes em 3 minutos. Pode ser desligado em Definições › Sistema.
- **Arranque mais fiável**: abrir de propósito o ecrã inicial MG já não bloqueia o arranque seguinte; se o ecrã inicial
  MG não aparecer, o launcher abre na mesma; se outra app remover o seu serviço de acessibilidade, volta a colocá-lo;
  aviso se estiver instalado outro launcher.
- **Logótipos de rádio**: Austrália e América do Sul (pacotes transferíveis), e o país pode ser escrito à mão (botão
  Código).
- **CarPlay / Android Auto**: abre com um só toque e tem o seu próprio ícone na barra enquanto o telemóvel está ligado.
- **Definições**: removido o espaço em branco entre o painel do Carro e a Barra inferior.

## 0.3.8
- **Grupo Condução** na barra (ícone do carro entre as linhas da faixa): LKA, One Pedal, **assistente de condução**
  (Off / ACC / TJA) e **sensação do pedal do travão** (Comfort / Medium / Sport) num único painel, só os comandos que o
  carro tem. Assistente e pedal só podem ser alterados com o carro parado.
- **Recirculação de 3 estados** como na app de climatização original: Interior → Exterior → Auto, com ícone variável.
- **Temperatura interior removida**: o carro não a envia para o ecrã (o valor "ambiente" era a temperatura exterior).
  As definições explicam porquê.
- **Página Apps**: com **Editar** podes agora esconder também as apps do carro, não só as instaladas.
- **Botão Início**: agora traz sempre de volta o launcher. No firmware, o ecrã inicial MG tem prioridade e o Android
  escolhia-o sempre, mesmo com o launcher definido como ecrã inicial predefinido (acontecia em quase todos os carros).
- **Temperatura exterior**: acabaram os falsos 0° quando o carro ainda não tem a leitura.

## 0.3.7
- **Ventilação em OFF**: o carro não aceita a ventilação a 0 e voltava a pô-la a 1 passado um momento. Tal como na app
  original, a ventilação vai de 1 para cima e OFF desliga agora mesmo a climatização.

## 0.3.6
- **Escolhe as tuas jantes** nas definições (Carro, por baixo da cor): tampões pretos 16″, Aero bicolor 17″ (de série),
  18″ Luxury / Trophy e 18″ XPOWER. Aparecem no carro do ecrã inicial e na pré-visualização.
- **Temperatura exterior mais fiável**: o launcher verifica o indicador de validade do firmware, como o painel original,
  e deixa de mostrar valores inválidos como -40°.
- **Temperatura interior escondida**: o carro não a fornece através das propriedades padrão. A chamada "ambiente" é a
  temperatura exterior, que aparecia como interior com a opção ligada. O launcher procura-a agora entre todas as
  propriedades do carro e escreve o que encontra nos registos, para que possa ser adicionada numa versão futura.
- **Dongles CarPlay / Android Auto**: os que aparecem como iPhone ou como telemóvel Android (ex. SmartBox) passam também
  a ser reconhecidos. Se nenhuma sessão começar após o tempo de espera, o dispositivo é reiniciado.
- **Janela de novidades em cada versão**, com as novidades dessa versão.

## 0.3.5
- **Botão da climatização**: se o [MG4 Clima](https://github.com/ernestomicco2026-cell/HVAC-Clima-MG4) estiver
  instalado, abre-o diretamente (o novo ecrã de climatização em estilo Tesla), sem mostrar por instantes a climatização
  original. Sem o MG4 Clima fica tudo como antes.

## 0.3.4
- **O ecrã inicial abre sozinho ao arrancar**: os registos desta versão mostram que o ecrã inicial MG chega muitas vezes
  *depois* do launcher (29 a 81 segundos depois), quando a verificação de arranque já tinha terminado. Agora, até o ecrã
  inicial MG aparecer, o launcher espera por ele (até 3 minutos) e depois volta para a frente; *Premir Início sozinho*
  também volta a tentar em vez de tentar uma só vez. Câmara traseira, CarPlay/Android Auto, chamadas e um ecrã inicial
  MG aberto de propósito não são tocados.
- **Acabaram os crashes ao arrancar**: antes de o sistema ser desbloqueado, as definições do launcher não podem ser
  lidas; o launcher espera agora pelo desbloqueio em vez de fechar a cada arranque.
- **Percentagem da bateria em grande** (Definições → Início): troca os km com a percentagem.

## 0.3.3
Correções a partir dos testes no SWI69 (firmware EH32 LL R45), feitas com os serviços originais desta versão.
- **Botão 360°/câmara**: o launcher lê a configuração das câmaras do carro, tal como o ecrã inicial MG original. Se o
  carro não tiver câmaras o botão não aparece; se as tiver, abre a mesma app que o ecrã inicial original (câmara
  traseira, AVM ou vista 360°).
- **Mudança do rádio para Bluetooth** corrigida: o launcher pede à app Multimédia do carro para mudar de fonte com o
  mesmo comando do ecrã inicial original, em vez de tomar ele próprio o áudio. Acabou a alternância reproduzir/pausa.
- **Desinstalar a partir do carro**: definições → *Desinstalar MG4 Launcher*. Repõe o ecrã inicial MG original como
  predefinido e remove o launcher, sem computador.
- **Temperatura interior/exterior e percentagem da bateria maiores**, mais claras e fáceis de ler durante a condução.

## 0.3.2
As mesmas alterações das versões SWI68 0.8.2 e 0.8.3, com os serviços do SWI69.
- **Botões agrupados** na barra: **Climatização** (A/C, AUTO, recirculação). Um toque abre um painel com mosaicos grandes
  por cima da barra (fecha quando tocas fora ou sozinho após alguns segundos); toque longo: A/C. Funcionam também com a
  barra grande, que volta a ter o mini leitor. Podem ser desligados nas definições (*Botões agrupados*). O grupo
  **Conforto** (bancos e volante aquecidos) não aparece: no SWI69 as apps originais do carro não usam estes comandos.
- **LKA** (manutenção na faixa) e **OPD** (One Pedal Drive) na barra, com o estado real do carro e os mesmos comandos da
  app de definições do Veículo: só comando manual, nada automático ao arrancar. Só aparecem se o carro os tiver; podem
  ser escondidos.
- **Pacotes de logótipos de rádio por país**, para FM e DAB: transferidos uma vez (com verificação de integridade) e
  depois funcionam sem ligação; país automático (a partir do **fuso horário** do carro, depois do idioma do launcher,
  confirmado pelas estações DAB) ou um ou mais países à tua escolha, *Atualizar* e *Eliminar* nas definições, instalação
  a partir de uma pen USB. Os nomes DAB que começam por `#` e as variantes de estações (ex. RTL 102.5) encontram o seu
  logótipo.
- **Nomes das estações sempre visíveis**: a lista de estações e os favoritos mostram sempre logótipo, nome e frequência
  (ou DAB+). Só a capa grande mantém o logótipo sozinho, com o nome ao lado.
- **Reinício de um dongle CarPlay/Android Auto** que não liga: só com um dongle sem fios reconhecido (nunca com um
  telemóvel ligado por cabo nem com uma pen USB), no máximo 2 tentativas por arranque, nunca durante uma chamada. Tempo
  de espera ajustável e um botão *Reiniciar CarPlay/AA* nas definições.
- Launcher mais leve: registos sem linhas de sistema repetitivas, textos e ícones não usados removidos, imagens do carro
  mais leves (idênticas), logótipos já não incluídos dentro da app.

## 0.3.1
**Correções**
- **CarPlay / Android Auto**: anterior, reproduzir/pausa e seguinte (painel Multimédia e mini leitor) funcionam agora
  também com adaptadores CarPlay sem fios (ex. AutoKit). Tal como o ecrã inicial original, o launcher envia sempre as
  teclas do serviço CarPlay/Android Auto (premir e largar); os comandos multimédia do Android só são usados se esse
  serviço não estiver ligado.
- Reproduzir/pausa no CarPlay é uma única tecla de alternância: só é premida se o estado for diferente do pretendido,
  por isso escolher a fonte CarPlay já não põe a música em pausa.
- Quando o CarPlay ou o Android Auto começam a tocar passam a ser a fonte ativa, e os botões controlam o telemóvel.
- Diagnóstico: cada tecla enviada com a resposta do serviço, e o estado de reprodução do CarPlay.

## 0.3.0
Nova geração: o mesmo grafismo e funções da versão SWI68 0.8.0, com os serviços do SWI69.

**Novidades**
- **Botões de carregamento** (opção, em vez dos mosaicos por baixo do carro): limite de carga (40…100 %), corrente AC
  (6 A, 8 A, 16 A, Máx) e iniciar/parar, que deteta sozinho se o carro está ligado para carregar ou para V2L. Usam os
  mesmos comandos da Gestão de carregamento da app Energia, só com valores que o carro aceita, e pedem confirmação antes
  de iniciar ou parar. Quando desligados, o carro fica com o espaço.
- **Recirculação** na barra da climatização, com o mesmo comando do ecrã inicial original (escondida se não for suportada).
- Opção **Barra grande**: botões da climatização maiores, o mini leitor dá lugar.
- **Data** ao lado da hora (opção, desligada por predefinição), no idioma escolhido.
- O estado só aparece durante o carregamento ou com V2L (tipo, potência, tempo restante): "Pronto" e o consumo médio
  foram removidos (o carro devolvia sempre um valor inválido).
- **Unidade da pressão** dos pneus: Automática (como no quadrante), bar, kPa ou psi.
- **Logótipos de rádio**: pasta **MG4Launcher/loghi** para os teus (têm prioridade), logótipos transferidos guardados
  para sempre e reutilizados sem ligação, o logótipo substitui o nome na capa; espaço para um pacote de logótipos
  incluído.
- **Farol de nevoeiro traseiro**: Automático (escondido se a barra do sistema já mostrar o seu indicador), Mostrar ou
  Esconder.
- Botão **360°** na barra, que abre as câmaras como o ecrã inicial original.
- **Premir Início sozinho após ligar** (desligado, 5, 10, 15, 20 ou 30 segundos): apenas uma vez, só por cima do ecrã
  inicial MG.
- Janela de **Novidades** no primeiro arranque após uma atualização.
- Idioma **polaco**.
- Definições como no SWI68: interruptor **Usar como início predefinido** e **modo oficina** (1, 3 ou 7 dias com o ecrã
  inicial MG), aviso de atualização opcional em cima.

**Correções**
- **Mudança Rádio ↔ Bluetooth**: antes de iniciar a música, o launcher pede ao carro a fonte de áudio Bluetooth, tal
  como a app Multimédia original (o carro ficava no rádio). Passados 3 segundos o resultado vai para os registos; se não
  tiver arrancado, abre-se a página Bluetooth da app Multimédia. Com o CarPlay ligado, um aviso explica que o áudio do
  iPhone passa pelo CarPlay.
- **CarPlay / Android Auto** como fonte ativa: seguinte e reproduzir/pausa controlam o telemóvel.
- Instalado num carro **SWI68** (ou num dispositivo que não seja um MG4 SWI69), mostra um aviso com um link para a versão
  certa e não tenta ligar-se.
- Se faltar uma app original abre-se o seu ecrã principal; se faltar por completo, o botão fica desativado (registado
  uma vez, não a cada toque).
- Temperatura interior: se o carro não a fornecer, não volta a ser lida e a opção fica escondida.
- Valores vazios do gestor da bateria já não causam um erro a cada 2 segundos.
- Logótipos de rádio sem rede: as tentativas fazem pausa em vez de milhares de erros.
- Envio de registos: um ficheiro que já lá está deixa de ficar na fila.
- O ecrã inicial tem o tamanho final desde a primeira imagem: o carro já não encolhe quando chega a pressão dos pneus.
- Os separadores Mapa e CarPlay dizem claramente que são atalhos; durante a navegação com CarPlay / Android Auto, o
  painel mostra a próxima manobra.
- As tuas definições da 0.2.x (idioma, casas decimais, TPMS, temperatura interior) são mantidas.

## 0.2.7
- **O launcher arranca quando o carro liga**: se ao arrancar o sistema abrir o ecrã inicial MG original em vez do
  launcher, o launcher volta sozinho para a frente (no máximo 3 vezes, e só no primeiro minuto após ligar). Não faz nada
  se outra app estiver à frente (câmara de marcha-atrás, CarPlay, Android Auto, chamada, avisos do sistema) ou se
  abriste de propósito o ecrã inicial MG a partir das definições. Se o teu carro não tiver o problema, a verificação não
  faz nada.
- **Arranque mais rápido**: o launcher ativa sozinho um pequeno serviço de acessibilidade ("MG4 Launcher · arranque
  rápido"), que o Android liga logo no arranque do sistema, antes do sinal de arranque concluído (que chega cerca de 30
  segundos após ligar). O launcher volta então para a frente assim que o ecrã inicial MG aparece, em vez de esperar.
  O serviço só vê que app está à frente, nenhum conteúdo, e só funciona no primeiro minuto após ligar ou acordar o
  ecrã; outros serviços de acessibilidade já ativos ficam como estavam. A primeira verificação mantém-se como recurso se
  o serviço não estiver ativo.
- **Ecrã inicial MG aberto pelo botão Início**: nalguns SWI69 o botão Início (ou uma app que remapeia botões, como o
  MG4 Control) abre o ecrã inicial MG pelo nome, ignorando o ecrã inicial predefinido. Agora, com o launcher definido como
  ecrã inicial, o serviço substitui o ecrã inicial MG sempre que este aparece, não só ao ligar. Não faz nada se o abriste
  de propósito a partir das definições do launcher ou se outra app estiver à frente; se o ecrã inicial MG voltar mais de
  3 vezes em 10 segundos, para durante 2 minutos. Sem o serviço fica só a verificação ao ligar.
- Ao arrancar, o launcher confirma que é o ecrã inicial predefinido, caso uma atualização do sistema o tenha reposto.
- **Definições Android** e **Ficheiros Android** no fim das apps do carro (página Apps), com nomes e ícones diferentes
  dos da MG; cada um só aparece se o carro tiver mesmo essa app. As Definições e Ficheiros MG ficam como antes.
- Página Apps: o título da secção volta a ser "CARRO" (a 0.2.6 mostrava "Carro").
- Diagnóstico: novas entradas para o arranque (ligar, app à frente, recuperação do ecrã inicial, ecrã inicial
  predefinido, tempos de arranque, serviço de acessibilidade, ecrã inicial MG substituído a partir do botão Início, apps
  que remapeiam botões) e para as apps do sistema.

## 0.2.6
- **Novas definições**: menu de secções à esquerda (Carro, Início, Aspeto, Condução, Sistema) e conteúdo à direita,
  sem deslizar. Linhas grandes com uma explicação curta, interruptores e botões que seguem o "Tamanho dos comandos",
  cores do tema dia/noite. Com volante à direita, o menu passa para a direita.
- **Versão sempre visível** no fundo do menu, com **Instalar** quando há uma nova versão disponível.
- **Música Bluetooth que passa para o rádio após uma notificação**: se o rádio arrancar sozinho logo depois de a música
  (Bluetooth, USB ou online) entrar em pausa, passados cerca de 2,5 segundos o launcher retoma a fonte que estavas a
  ouvir. Não faz nada se foste tu a escolher o rádio (fonte, banda, estação), e no máximo duas vezes por minuto.
- A **temperatura interior** pode ser ativada nas definições (secção Início), desligada por predefinição. Quando está
  ligada e o carro não a fornece, aparece "— °", nunca 0°.
- Diagnóstico: novas entradas para a retoma automática da música.

## 0.2.5
- **Tamanho dos comandos** nas definições: Normal, Grande (×1,15) e Muito grande (×1,3), só nos comandos de toque.
- **Lado de condução** (como o carro, esquerda ou direita): com volante à direita, o ecrã inicial fica espelhado.
- Canto superior esquerdo livre nos carros que mostram sempre o indicador de luzes do sistema.
- Música online: o botão só aparece nos carros onde a função está ativa (antes desaparecia ao ser tocado).

## 0.2.4
- Temperatura interior escondida quando o carro não a fornece (podia mostrar "0° interior").
- Pressão dos pneus: se o serviço do carro devolver 0, o launcher tenta as propriedades do sistema automóvel do Android
  (com uma nova permissão só de leitura).

## 0.2.3
- **Percentagem da bateria com uma casa decimal** (ex. 88,1%), pode ser ativada nas definições.
- **Pressão dos pneus (TPMS)** por baixo das rodas do desenho do carro (dianteira por baixo da roda da frente, traseira
  por baixo da de trás, na unidade escolhida no quadrante; âmbar quando o carro assinala um problema), pode ser ativada
  nas definições.
- **Temperatura interior** por baixo da exterior, quando o carro a fornece.

## 0.2.2
- Nome correto do software (**SWI69**) e do repositório (**Mg4-Launcher-SWI69**). Se o antigo repositório
  Mg4-Launcher-SW169 estava guardado nas definições, o launcher passa sozinho para o novo nas atualizações.

## 0.2.1
- Nome correto do software: **SWI69** (não SW169) no repositório, nos ficheiros APK e na pasta dos registos.

## 0.2.0
- **Relógio** no painel da bateria, tão grande como a autonomia; percentagem ao lado da barra da bateria.
- **Comandos da climatização maiores** para usar durante a condução: temperatura e ventilação com botões de 68 dp sobre
  um fundo, novos botões **A/C** e **AUTO**; barra inferior de 100 dp e mini leitor mais compacto.
- **Faróis de nevoeiro**: traseiro (e dianteiros, se existirem) diretamente na barra inferior.
- **Indicadores de Bluetooth e Wi-Fi** (4 barras) em cima à direita.
- Com mais de 4 fontes multimédia, só o ícone nas não selecionadas.

## 0.1.4
- **Envio automático de registos** para o repositório privado do programador (ao arrancar, a cada 30 minutos, com Guardar
  registo; em fila quando não há ligação), com interruptor e estado nas definições.
- **Aviso discreto de nova versão** em baixo à direita com Atualizar / Mais tarde, verificado a cada 6 horas.

## 0.1.3
- Atualizações mais fiáveis: acabou o erro 403 durante a verificação.

## 0.1.2
- Cartão de navegação redesenhado com o estado do telemóvel e um botão Abrir CarPlay / Android Auto.
- Rádio: lista de estações ao lado dos comandos (DAB a partir do serviço de rádio, FM a partir da pesquisa e das estações
  ouvidas), FM / DAB por cima da lista, ★ para os favoritos, Pesquisar / Atualizar; disposição adaptada ao ecrã.
- **Multilingue**: italiano, inglês, espanhol, alemão, português, francês, turco; escolhido nas definições, com
  **Como o carro** a seguir o idioma do sistema.

## 0.1.1
- Botão Câmaras removido: os MG4 com SWI69 não têm câmara 360°.
- Navegação só através de CarPlay / Android Auto: removidos os botões Casa / Trabalho, o botão "MG" e a definição do
  navegador predefinido; o launcher deixa de se ligar ao serviço de navegação MG.

## 0.1.0
- Primeira versão para **SWI69 Color Radio**, com o grafismo e as correções da versão SWI68 0.4.1.
- Serviços do carro reescritos para o SWI69 (hub `caradapter`, propriedades `bms` do CarService, sessões multimédia
  Android padrão).
- Intervalo da climatização **16–30 °C**; favoritos do rádio guardados pelo launcher; V2L e o carro abrem a app Energia;
  botão Câmaras como no ecrã inicial SWI69 original; botão do navegador MG só quando existe; atualizações só a partir
  deste repositório.
