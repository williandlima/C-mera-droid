# Security Cam — App próprio (sem apps de terceiros)

App Android nativo (Kotlin + CameraX) que transforma o celular numa câmera de
segurança: transmite vídeo ao vivo (MJPEG) por HTTP com usuário/senha, e grava
automaticamente um clipe local quando detecta movimento.

## O que o app faz
- Câmera traseira captura frames continuamente (CameraX `ImageAnalysis`)
- Serve stream MJPEG em `http://<ip-do-celular>:<porta>/video`, protegido por
  HTTP Basic Auth (usuário/senha configurados na tela do app)
- Detecta movimento comparando a luminância média entre frames; ao detectar,
  grava um clipe de 15s em `Filmes/SecurityCam` via `MediaStore`
- Roda como **Foreground Service** com wake lock, para não ser encerrado pelo
  Android quando a tela apaga ou o app vai para segundo plano

## Como abrir e compilar

1. Abra o **Android Studio** (Hedgehog ou mais recente)
2. **File → Open** → selecione a pasta `SecurityCam` (a raiz do projeto)
3. Deixe o Gradle sincronizar (ele vai baixar CameraX e NanoHTTPD automaticamente
   — precisa de internet na primeira sincronização, mas depois de compilado o
   APK final não depende de mais nada online)
4. Conecte o celular antigo via USB (ative "Depuração USB" nas Opções do
   desenvolvedor) ou gere um APK e transfira manualmente
5. **Run ▶** para instalar direto, ou **Build → Build Bundle(s)/APK(s) → Build APK(s)**
   para gerar o instalador

## Primeira execução no celular-câmera

1. Abra o app, conceda as permissões de Câmera, Microfone e Notificações
2. Preencha usuário, senha e porta (padrão 8090)
3. Toque em **"Iniciar câmera"**
4. Vá em **Configurações → Bateria → Otimização de bateria → Security Cam →
   Não otimizar** (essencial, senão o Android mata o serviço em segundo plano)
5. Deixe o celular sempre no carregador

## Acesso local (na mesma rede Wi-Fi)

No navegador de qualquer dispositivo na mesma rede:
```
http://<ip-local-do-celular>:8090
```
O IP local aparece em Configurações → Wi-Fi → detalhes da rede conectada.
O navegador vai pedir usuário/senha (a caixa nativa do Chrome/Safari).

## Acesso remoto (fora de casa) — port-forward + DDNS

Como você optou por não usar VPN, o acesso remoto exige expor a porta do
celular diretamente na internet através do seu roteador. Isso funciona, mas
tem implicações de segurança que valem a pena entender:

### Passo a passo

1. **IP fixo local para o celular**: no roteador, reserve um IP fixo (DHCP
   reservation) para o MAC address do celular-câmera, para a regra de
   port-forward não quebrar quando o IP local mudar
2. **Port forward no roteador**: crie uma regra redirecionando uma porta
   externa (ex: `8443`) para `<ip-local-do-celular>:8090`
   — o menu geralmente fica em "NAT", "Port Forwarding" ou "Virtual Server"
3. **DDNS**: como seu IP público de internet muda com o tempo, cadastre um
   serviço de DNS dinâmico gratuito (ex: No-IP, DuckDNS, Dynu) — muitos
   roteadores já têm um cliente DDNS embutido nas configurações, sem precisar
   de app nenhum. Isso te dá um endereço fixo tipo `suacasa.duckdns.org`
4. Acesse remotamente por:
   ```
   http://suacasa.duckdns.org:8443
   ```

### ⚠️ Riscos de expor direto na internet (sem VPN)

- O usuário/senha do Basic Auth trafega **sem criptografia** (é só base64,
  não HTTPS) — alguém capturando o tráfego na rede consegue ler a senha.
  Recomendo fortemente **não reusar** essa senha em nenhum outro lugar
- Bots que varrem a internet por portas abertas vão eventualmente encontrar
  essa porta e tentar login por força bruta. Use uma senha longa e aleatória
- Se quiser reduzir esse risco no futuro sem abrir mão do "sem apps externos",
  dá pra evoluir o app para servir HTTPS com certificado autoassinado — é mais
  trabalho, mas está dentro do que dá pra fazer no mesmo projeto

## Estrutura do código

```
app/src/main/java/com/willian/securitycam/
├── MainActivity.kt          — tela de configuração e start/stop
├── CameraStreamService.kt   — captura de câmera, detecção de movimento, gravação
├── MjpegHttpServer.kt       — servidor HTTP (NanoHTTPD), auth e stream MJPEG
└── FrameHolder.kt           — buffer thread-safe do frame mais recente
```

## Ajustes que você provavelmente vai querer fazer

- `MOTION_THRESHOLD` em `CameraStreamService.kt` — sensibilidade da detecção
  de movimento (menor = mais sensível, mais falsos positivos)
- `RECORDING_DURATION_MS` — duração de cada clipe gravado
- `Quality.SD` em `bindCamera()` — trocar para `Quality.HD` se o celular
  aguentar (mais consumo de CPU/bateria)
- Qualidade do JPEG do stream (`compressToJpeg(..., 70, ...)` em
  `CameraStreamService.kt`) — baixe para 40-50 se a rede remota for lenta
