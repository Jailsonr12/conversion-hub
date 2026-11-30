# Plano — job de envio para a Meta CAPI

> Escopo: pegar os eventos `PENDING` da `inbound_event`, montar o evento da
> CAPI, enviar, marcar o resultado e tentar de novo quando der. **Fora daqui:**
> Google, multi-cliente, alertas (ordem pós-MVP do `decisoes.md`).
> Regras de base: `regras-do-jogo.md`. Desenho original: `estudo-integracoes.md` 3.1 e 5.2.

```mermaid
flowchart TD
    A["@Scheduled a cada minuto"] --> B["Pega até N PENDING vencidos<br/>FOR UPDATE SKIP LOCKED"]
    B --> C{"event_time passou<br/>do prazo?"}
    C -- sim --> D[EXPIRED]
    C -- não --> E[Monta o evento CAPI<br/>a partir do payload]
    E --> F[POST na Meta]
    F --> G{resposta}
    G -- ok --> H[SENT]
    G -- "erro do evento (4xx)" --> I[FAILED, sem retry]
    G -- "5xx / timeout / 429" --> J["attempts+1<br/>next_attempt_at = backoff"]
    G -- "token inválido" --> K["para o lote, continua PENDING<br/>log ERROR"]
    J --> L{"passou de 5<br/>tentativas?"}
    L -- sim --> I
    I --> M["alerta: investigar<br/>(log ERROR + health DOWN)"]
    M --> N["corrigido: reenvio manual<br/>FAILED → PENDING"]
    N --> B
```

*O caminho de um evento `PENDING` até `SENT` ou `EXPIRED`. `FAILED` não é o fim: é uma parada para investigar, e o evento pode voltar para `PENDING`.*

## Fatos que mudam o desenho

1. **Evento `website` exige `client_user_agent` e `event_source_url`.** O webhook
   da Hotmart **não traz** o user agent do comprador. Sem ele, um `Purchase`
   com `action_source = website` pode ser recusado. **[a confirmar no J0]**
2. **A Hotmart tem integração nativa com Pixel/CAPI.** Se o produtor já usa, a
   mesma venda chega à Meta pela Hotmart **e** por nós, com `event_id`
   diferentes → **2 vendas**. **[a confirmar no J0 e com cada cliente]**
3. **Versão da API:** a mais nova é a **v26.0** (29/07/2026). Fica configurável.

## Decisões

| # | Decisão | Estado |
|---|---|---|
| E1 | `action_source` | **Fechada: `website`.** O J0 (28/11/2026) mostrou que a Meta aceita sem user agent (resultado em `estudo-integracoes.md`). Antes do J0: `website` sem user agent é aceito? Se não, `system_generated` ou `other`. A escolha é uma declaração à Meta: precisa ser verdadeira. |
| E2 | Integração nativa da Hotmart | **Aberta.** Regra provisória: não ligar o envio para um cliente que já usa a CAPI nativa da Hotmart, até saber se dá para usar o mesmo `event_id`. |
| E3 | Prazo | Marcar `EXPIRED` quando `event_time` passar de **6 dias**: 1 dia de margem antes do limite de 7. |
| E4 | Retry | **5 retentativas** depois do primeiro envio (6 envios no total), esperando 1 min, 5 min, 30 min, 2 h e 12 h (~15 h). Se a 5ª retentativa falhar → `FAILED`. (Ajustado no J5: "5 tentativas" com 5 esperas não fechava a conta.) |
| E9 | **Significado do `FAILED`** | **"Precisa de investigação", não "perdido".** (Ideia de 28/11/2026.) Falhar ~15 h seguidas ou receber erro de evento indica mudança na Meta ou bug nosso. O evento fica parado, o alerta dispara, corrige-se a causa e **reenvia-se** dentro do prazo. |
| E10 | Reenvio | Comando documentado (runbook) que volta `FAILED` → `PENDING` com `attempts = 0`, **só** para `event_time` dentro de 6 dias. Um `FAILED` que passa de 6 dias vira `EXPIRED` sozinho. |
| E11 | Alerta no MVP | Log `ERROR` a cada `FAILED` (sem dado pessoal) + `/actuator/health` **`DOWN`** enquanto houver `FAILED` ou `PENDING` atrasado há mais de 1 h. Um monitor externo consulta o health. Notificação no celular: `backlog.md` B4. |
| E12 | Lote com um evento ruim | A Meta recusa o **lote inteiro** se um evento for inválido. Lote recusado por erro de evento → reenvia **um por um**; só o ruim vira `FAILED`. (Decidido no J5.) |
| E5 | Classes de erro | Erro do **evento** (4xx de validação) → `FAILED` sem retry. **Transitório** (5xx, timeout, 429) → retry. **Credencial** (token inválido/expirado) → não gasta tentativa: para o lote, mantém `PENDING`, log `ERROR`. |
| E6 | Lote | Até **50 eventos** por requisição (a Meta aceita 1.000). Se um evento do lote passar de 7 dias, a Meta recusa o lote inteiro — o E3 impede isso. |
| E7 | Concorrência | `FOR UPDATE SKIP LOCKED`: duas instâncias nunca pegam o mesmo evento. |
| E8 | Teste antes de produção | `META_TEST_EVENT_CODE` opcional: com ele, tudo vai para o **Test Events** e não afeta campanha. |

## Tarefas

Ordem por dependência: fato real → config → lógica pura → HTTP → banco → job.
`[SEGURANÇA]` = toca credencial ou dado pessoal.

### J0 · Teste manual no Test Events ✅
- **Precisa de:** conta no Meta Business, um **pixel** (pode ser de teste), um **token** de acesso da CAPI e o **código de teste** do Test Events. `[SEGURANÇA]`
- **O quê:** mandar à mão, com `curl`, o evento montado a partir da fixture.
- **Feito (28/11/2026):** a conta Meta do dev é restrita, então o teste usou o portfólio de uma parceira, que gerou o token. Dataset de teste `1818879839377067`. Respostas de sucesso e erro registradas em `estudo-integracoes.md`.
- **Efeito no negócio:** o token sempre é do cliente, então o serviço funciona. Mas o dev provavelmente não pode ser adicionado como parceiro no portfólio do cliente: diagnóstico via prints ou via o cliente.
- **Aceite:**
  - o evento aparece no Test Events;
  - fica registrado no `estudo-integracoes.md` qual `action_source` foi aceito sem user agent (fecha E1);
  - fica registrado o formato da resposta de sucesso e de erro (para o J3).

### J1 · Configuração da Meta ✅
- **Arquivos:** `config/MetaProperties.java`, `application.properties`
- **O quê:** `META_PIXEL_ID`, `META_ACCESS_TOKEN` (segredo), `META_API_VERSION` (padrão `v26.0`), `META_TEST_EVENT_CODE` (opcional). Mesmo padrão do T1: `${VAR:}` + `@NotBlank`, `toString` mascarado. `[SEGURANÇA]`
- **Aceite:** sem pixel ou token, a aplicação não sobe e diz qual variável falta; o token não aparece em log.

### J2 · Montar o evento da CAPI ✅
- **Arquivos:** `meta/MetaEventMapper.java`, teste `MetaEventMapperTest`
- **O quê:** linha da `inbound_event` → JSON da CAPI: `event_name`, `event_time` (segundos), `event_id` (`external_event_id`), `action_source` (E1), `user_data` (do payload, já com hash), `custom_data`. Lógica pura: entra no PIT.
- **Aceite:**
  - a linha da fixture gera `event_time` em segundos e `event_id = hotmart:HP…:purchase`;
  - `user_data` sai igual ao do banco (nenhum hash refeito, nenhum dado aberto);
  - com `META_TEST_EVENT_CODE`, o corpo leva `test_event_code`.

### J3 · Cliente HTTP da Meta ✅
- **Arquivos:** `meta/MetaClient.java`, teste `MetaClientTest` (servidor HTTP falso)
- **O quê:** `RestClient` com timeout; devolve o resultado classificado pelo E5: `OK`, `EVENT_ERROR`, `TRANSIENT`, `CREDENTIAL`. `[SEGURANÇA]`
- **Aceite:**

| Resposta da Meta | Resultado |
|---|---|
| 200 com `events_received` | `OK` |
| 400 com `is_transient:false` (ex.: `code 100`, confirmado no J0) | `EVENT_ERROR` |
| 500, 503, timeout | `TRANSIENT` |
| 429 | `TRANSIENT` |
| 401 com `code 190` (token inválido, confirmado no J0) | `CREDENTIAL` |

  - o token não aparece em log nem em mensagem de erro.

### J4 · Repositório do envio ✅
- **Arquivos:** `event/DeliveryRepository.java` (classe nova: o lado do envio fica separado do lado da entrada), teste com Testcontainers
- **O quê:** `claimDue(limit)` com `FOR UPDATE SKIP LOCKED`; `markSent`, `markRetry(next)`, `markFailed(erro)`, `markExpired`; `expireOldFailed()` (E10); `requeueFailed()` (E10, usado pelo runbook).
- **Aceite:**
  - duas transações chamando `claimDue` ao mesmo tempo nunca recebem a mesma linha;
  - `SKIPPED`, `SENT` e eventos com `next_attempt_at` no futuro nunca são pegos;
  - `last_error` nunca guarda o token.
  - `requeueFailed()` volta para `PENDING` só os `FAILED` com `event_time` dentro de 6 dias; os mais velhos ficam.

### J5 · O job ✅
- **Arquivos:** `meta/MetaDeliveryJob.java`, teste de ponta a ponta (Testcontainers + Meta falsa)
- **O quê:** o fluxo do diagrama. `@Scheduled` desligável por propriedade (para os testes).
- **Aceite:**

| Situação | Estado final |
|---|---|
| Meta responde OK | `SENT`, `sent_at` preenchido |
| Meta responde 500 | `PENDING`, `attempts = 1`, `next_attempt_at` ≈ +1 min |
| Falha transitória depois da 5ª retentativa | `FAILED` + log `ERROR` |
| Lote com 1 evento ruim e 2 bons | os 2 `SENT`, o ruim `FAILED` (E12) |
| `FAILED` reenviado pelo runbook e Meta OK | `SENT` |
| `FAILED` com `event_time` de 6 dias e 1 h | `EXPIRED` |
| Meta responde erro de evento | `FAILED` na hora |
| Token inválido | continua `PENDING`, `attempts = 0`, log `ERROR` |
| `event_time` com 6 dias e 1 h | `EXPIRED`, sem chamar a Meta |

### J6 · Log sem segredo ✅
- **O quê:** igual ao T7, para o job: contagens e chaves, nunca token, `user_data` ou payload.
- **Aceite:** teste com `OutputCaptureExtension` passando por todos os caminhos do J5.

### J6.5 · Health e runbook de reenvio ✅
- **Arquivos:** `meta/MetaDeliveryHealthIndicator.java`, `docs/runbook-reenvio.md`
- **O quê:** E11 no `/actuator/health`; runbook com o passo a passo de investigar um `FAILED` (ler `last_error`, achar a causa, corrigir, reenviar). `[SEGURANÇA]`: o health público só mostra `UP`/`DOWN`, sem detalhes.
- **Aceite:**
  - com um `FAILED` no banco, `/actuator/health` responde `DOWN`; sem nenhum, `UP`;
  - o corpo do health não mostra chave, erro nem contagem para quem não está autenticado;
  - o runbook, executado num banco de teste, faz o `FAILED` voltar e virar `SENT`.

### J7 · Ponta a ponta de verdade ✅
- **O quê:** app rodando + webhook da fixture com `curl` + job enviando ao **Test Events** real.
- **Aceite:** o evento aparece no Test Events; a linha fica `SENT`.

### J8 · Canário diário
- **Ideia (28/11/2026):** provar todo dia que a Meta ainda aceita o **nosso** formato, antes que uma venda real falhe.
- **Arquivos:** `meta/MetaCanaryJob.java`, teste com Meta falsa
- **O quê:** uma vez por dia, monta uma venda **fictícia** (dados inventados, com hash) e envia pelo **mesmo** `MetaEventMapper` e `MetaClient` das vendas reais, sempre com `test_event_code`: vai só para o Test Events, nunca para campanha. Não grava na `inbound_event`.
- **Por que no app e não no CI:** prova o servidor de produção (mesmas credenciais, mesma versão do código), não só o repositório.
- **Aceite:**
  - Meta aceita → log `INFO` com `events_received = 1`;
  - Meta recusa → log `ERROR` "a Meta recusou o canário" + `/actuator/health` `DOWN` até o próximo canário passar;
  - sem `META_TEST_EVENT_CODE` configurado, o canário não roda e avisa uma vez na subida (nunca manda venda fictícia para o pixel real).

## Pronto quando
- [x] `./mvnw test` passa com J1 a J6;
- [x] PIT inclui `MetaEventMapper` e a classificação de erro do `MetaClient`;
- [x] J7 feito com o Test Events real (30/11/2026);
- [ ] E1 e E2 fechadas e registradas.
- [x] Runbook de reenvio testado (J6.5).
- [ ] Canário rodando contra o Test Events real (J8).

## Fontes
- [Meta: parâmetros de evento de servidor](https://developers.facebook.com/docs/marketing-api/conversions-api/parameters/server-event)
- [Meta: usando a Conversions API](https://developers.facebook.com/docs/marketing-api/conversions-api/using-the-api)
- [Meta: Graph API v26.0](https://developers.facebook.com/docs/graph-api/changelog/version26.0)
