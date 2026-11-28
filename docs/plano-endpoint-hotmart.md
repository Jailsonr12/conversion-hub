# Plano — endpoint do webhook da Hotmart

> Escopo: receber o webhook, conferir, normalizar, fazer hash, gravar e
> responder. **Fora daqui:** o envio para a CAPI (job `@Scheduled`, próximo plano).
> Regras de base: `regras-do-jogo.md`.

```mermaid
flowchart TD
    A[POST /webhooks/hotmart] --> B{hottok certo?}
    B -- não --> C[401, não grava]
    B -- sim --> F[Normaliza e faz hash]
    F --> D{evento vai para a Meta?}
    D -- sim --> G[Upsert com status PENDING]
    D -- não --> E[Upsert com status SKIPPED]
    G --> H[200]
    E --> H
```

*O caminho do webhook dentro do endpoint, até a resposta para a Hotmart.*

## Arquitetura: um adaptador por plataforma

O MVP só tem Hotmart, mas já nasce modular: Kiwify, Shopify e os CRMs entram
como **uma classe nova cada**, sem mexer no núcleo.

```
source/
  WebhookSource.java          interface: name(), authenticate(headers, rawBody), toEvent(rawBody)
  hotmart/HotmartSource.java  a única implementação no MVP
  hotmart/HotmartWebhook.java records do JSON da Hotmart
event/
  CanonicalEvent.java         evento padrão, já normalizado, sem hash (só em memória)
  InboundEventRepository.java upsert
meta/
  UserDataHasher.java         normalização + SHA-256 (regras da Meta)
web/
  WebhookController.java      POST /webhooks/{source}: acha o WebhookSource pelo name()
```

- `authenticate` recebe o **corpo cru** (`byte[]`): a Shopify assina o corpo (HMAC), a Hotmart usa header. A interface serve aos dois.
- `{source}` desconhecido → **404**.
- Só o adaptador conhece o JSON da plataforma. Do `CanonicalEvent` em diante, nada sabe de Hotmart.

## Decisões

| # | Decisão | Estado |
|---|---|---|
| D1 | Evento que o MVP não envia, conhecido ou não (`PURCHASE_REFUNDED`, um `PURCHASE_XYZ` futuro) | **200, sempre.** Erro faz a Hotmart desativar o webhook. O evento é **gravado** com status `SKIPPED`. |
| D2 | Falha ao gravar no banco | Responde 500: nada foi gravado, e a Hotmart reenvia. |
| D3 | `event_time` | `data.purchase.approved_date` se vier; senão `creation_date`. Ambos em **ms** → converter para segundos. Confirmado no T0. |
| D4 | Payload gravado | Sem e-mail/telefone/nome abertos: trocados pelos hashes. **Sem o campo `hottok`**, que a Hotmart também manda no corpo. Substitui o "payload bruto" do `estudo-integracoes.md` 3.3. |
| D6 | `source_event_key` | Com compra: `{transaction}:{event}`, igual em qualquer reenvio. Sem compra (`CLUB_*`, assinatura): o `id` do envelope. |
| D7 | Campo esperado que sumiu (Hotmart renomeou) | **MVP:** só aviso, no T4. **Depois:** guardar o JSON cifrado por 7 dias para reprocessar — `backlog.md` B1. |
| D5 | Mapa de eventos no MVP | Só `PURCHASE_APPROVED` → `Purchase` (`PENDING`). Todo o resto autenticado é gravado como `SKIPPED`: reembolso e chargeback servem para medir a taxa de reembolso por produto. |

## Tarefas

Ordem por dependência: dados → lógica → endpoint. `[SEGURANÇA]` = toca dado pessoal ou autenticação.

### T0 · Capturar um webhook real ✅ (28/11/2026)
- **Feito:** 16 tipos de evento capturados via túnel rápido. Fixtures: `purchase-approved.json`, `purchase-refunded.json`, `club-first-access.json`, com dados falsos e `hottok = HOTTOK_DE_TESTE`.

<details><summary>Escopo original</summary>

- **Arquivos:** `src/test/resources/fixtures/hotmart/purchase-approved.json`
- **O quê:** disparar o webhook de teste da Hotmart e salvar o JSON, com **dados falsos** no lugar dos reais. `[SEGURANÇA]`
- **Aceite:**
  - o arquivo existe e não contém e-mail, telefone ou nome reais;
  - fica registrado no `estudo-integracoes.md` se o envelope tem um `id` único de entrega, e o nome exato do campo de data de aprovação.

</details>

### T0.5 · Migração V2: status `SKIPPED` ✅ (28/11/2026)
- **Arquivos:** `db/migration/V2__add_skipped_status.sql`, `InboundEventMigrationTest`
- **O quê:** trocar o `CHECK` do `status` para aceitar `SKIPPED`. A V1 não se edita: já está aplicada no `main`.
- **Aceite:** `UPDATE ... SET status = 'SKIPPED'` passa; `status = 'ENVIADO'` continua recusado.

### T1 · Configuração do hottok ✅ (28/11/2026)
- **Arquivos:** `config/HotmartProperties.java`, `application.properties`
- **O quê:** `@ConfigurationProperties("hub.hotmart")` com `hottok`, lido de `HOTMART_HOTTOK`. `[SEGURANÇA]`
- **Aceite:**
  - sem `HOTMART_HOTTOK`, a aplicação **não sobe** e a mensagem diz qual variável falta;
  - o valor não aparece em log nem no `/actuator/env`.
- **Achado:** `${HOTMART_HOTTOK}` sem padrão faz o Spring usar o **texto literal** como valor, e a aplicação subiria. Por isso é `${HOTMART_HOTTOK:}` + `@NotBlank`. Há um teste que documenta isso.

### T2 · Ler o JSON da Hotmart ✅ (28/11/2026)
- **Arquivos:** `source/hotmart/HotmartWebhook.java` (records), teste `HotmartWebhookTest`
- **O quê:** records com só os campos usados (`event`, `creation_date`, `data.buyer`, `data.purchase`). Campo desconhecido é ignorado.
- **Aceite:** a fixture do T0 vira objeto com `event = PURCHASE_APPROVED` e `transaction` preenchido; um campo extra no JSON não quebra.
- **Extra:** `Buyer` e `Address` têm `toString` mascarado, e o `hottok` do corpo não é mapeado.

### T3 · Normalizar e fazer hash ✅ (28/11/2026)
- **Arquivos:** `meta/UserDataHasher.java`, teste `UserDataHasherTest`
- **O quê:** regras da seção 5a. SHA-256 em hex minúsculo. `[SEGURANÇA]`
- **Aceite:**
  - `"  Maria@Gmail.com "` → `8ff54eeab415dc1a98c472d605195268015352a8b462ab174fe2525b1460e9d6`
  - `"(51) 99999-8888"` → `197aea5afeb32a160df2f4b29b74fa4c898a51d003bb7b47368988b188e98ef2` (DDI 55 acrescentado)
  - campo vazio ou nulo → não entra no resultado (nunca o hash de `""`).
- **Feito:** `event/UserData` (dados abertos, só em memória) + `meta/UserDataHasher` → mapa `em, ph, fn, ln, ct, st, zp, country`. Telefone sem DDD (menos de 10 dígitos) é **descartado**, não adivinhado.

### T4 · Montar o evento interno ✅ (28/11/2026)
- **Arquivos:** `source/WebhookSource.java`, `source/hotmart/HotmartSource.java`, `event/CanonicalEvent.java`, teste `HotmartSourceTest`
- **O quê:** a interface e a implementação da Hotmart: `authenticate` (hottok em tempo constante, `MessageDigest.isEqual`) e `toEvent` (webhook → `CanonicalEvent`, D3, D4, D5). `[SEGURANÇA]`
  - `source = HOTMART`
  - `source_event_key` conforme D6
  - `external_event_id = "hotmart:{transaction}:purchase"`
- **Aceite:**
  - a fixture gera as chaves acima e `event_time` em segundos;
  - o `payload` gerado não contém o e-mail nem o telefone da fixture (busca por texto);
  - evento que não vai para a Meta → evento com `sendToMeta = false` (vira `SKIPPED`).
  - `PURCHASE_APPROVED` **sem e-mail e sem telefone** → log `WARN` com o `id` do evento e sem dado pessoal (D7). Teste com `OutputCaptureExtension`.
- **Feito:** payload gravável montado por **lista de permitidos** (campos conhecidos, sem o comprador): campo pessoal novo da Hotmart nunca entra. Só o header autentica; o `hottok` do corpo é ignorado. JSON inválido → `InvalidPayloadException`, sem repetir o corpo na mensagem.
- **Achado:** eventos `CLUB_*` mandam `creationDate` (camelCase); os de compra, `creation_date`. O record aceita os dois.

### T5 · Gravar com o upsert ✅ (28/11/2026)
- **Arquivos:** `event/InboundEventRepository.java`, teste `InboundEventRepositoryTest` (Testcontainers)
- **O quê:** o mesmo `INSERT ... ON CONFLICT DO UPDATE` do `InboundEventMigrationTest`, com `JdbcTemplate`.
- **Aceite:** gravar o mesmo evento 2 vezes → 1 linha com `received_count = 2`.
- **Feito:** `upsert(CanonicalEvent, hashedUserData)` devolve `id` e `received_count` (`duplicate()`). `PENDING` com `next_attempt_at`; `SKIPPED` sem. A cópia não altera o evento original.
- **Formato do `payload`** (o job da CAPI só terá o que está aqui):
  ```json
  { "source": {…lista de permitidos…}, "user_data": {"em": "<hash>", …}, "custom_data": {"value": 1500, "currency": "BRL"} }
  ```
  Reembolsos por produto: `payload->'source'->'product'->>'id'`.

### T6 · O endpoint ✅ (28/11/2026)
- **Arquivos:** `web/WebhookController.java`, teste `WebhookControllerTest` (MockMvc + Testcontainers)
- **O quê:** `POST /webhooks/{source}`. Acha o adaptador, chama `authenticate`, depois `toEvent`, faz o hash e grava. O controller não conhece nenhuma plataforma. `[SEGURANÇA]`
- **Aceite:**

| Requisição | Resposta | Banco |
|---|---|---|
| sem header | 401 | 0 linhas |
| hottok errado | 401 | 0 linhas |
| hottok certo + `PURCHASE_APPROVED` | 200 | 1 linha `PENDING` |
| a mesma de novo | 200 | 1 linha, `received_count = 2` |
| hottok certo + `PURCHASE_REFUNDED` | 200 | 1 linha `SKIPPED` |
| hottok certo + `PURCHASE_XYZ` (desconhecido) | 200 | 1 linha `SKIPPED` |
| JSON quebrado | 400 | 0 linhas |
| `POST /webhooks/nao-existe` | 404 | 0 linhas |
| corpo vazio | 400 | 0 linhas |

- **Feito:** os 9 casos em `WebhookControllerTest` (MockMvc + Postgres real). Teste manual com `curl` e o app de verdade: 200, 200 (contador 2), 200 `SKIPPED`, 401.

### T7 · Log sem dado pessoal ✅ (28/11/2026)
- **Arquivos:** os do T6; teste com `OutputCaptureExtension`
- **O quê:** logar só `source`, `source_event_key` e o resultado. `[SEGURANÇA]`
- **Aceite:** depois do fluxo do T6, o log capturado não contém o e-mail, o telefone nem o hottok da fixture.
- **Feito:** `LogPrivacyTest` passa por todos os caminhos (200, cópia, `SKIPPED`, 401, 400, 404, aviso D7) e confere o log inteiro, inclusive o do Spring, contra 11 valores proibidos. **Prova ao contrário:** um log plantado com o e-mail fez o teste falhar.

## Pronto quando ✅ (28/11/2026)
- [x] `./mvnw test` passa com T2 a T7 (69 testes);
- [x] os casos da tabela do T6 batem (9 automáticos + teste manual com `curl`);
- [x] `CLAUDE.md` atualizado com o próximo passo (o job da CAPI).
