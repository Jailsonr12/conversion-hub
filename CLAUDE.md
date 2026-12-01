# conversion-hub — estado do projeto

O plano de negócio completo está em `docs/plano-negocio.md`. Leia antes de sugerir escopo.

Recebe webhook de compra/lead (Hotmart, Shopify, CRMs), normaliza, aplica hash
SHA-256 e envia para Meta Conversions API e Google Ads. Log em PostgreSQL + retry.

## Feito
- Esqueleto Spring Boot 4.2 / Java 25 (Web, Validation, JPA, PostgreSQL, Flyway, Actuator, Testcontainers).
- `compose.yaml` com Postgres local. Teste de contexto passando.
- Postgres fixado na tag `19` (compose e Testcontainers). Não usar `latest`: ele pula de versão grande sozinho.
- `V1__create_inbound_event.sql`: tabela única `inbound_event`. Idempotência por
  `UNIQUE (source, source_event_key)`; a cópia soma em `received_count` via
  `ON CONFLICT DO UPDATE` (opção B). Estado do retry na própria linha.
- `V2__add_skipped_status.sql`: status `SKIPPED` (gravado, não vai para a Meta).
- `InboundEventMigrationTest`: 8 cenários das migrações num Postgres real.
- `HotmartProperties` (T1): hottok de `HOTMART_HOTTOK`; sem ela a aplicação não sobe. Nos testes vale `HOTTOK_DE_TESTE` (`src/test/resources/config/`). `/actuator/env` não exposto.
- `HotmartWebhook` (T2): records do webhook 2.0 (Jackson 3), só com os campos usados; ignora campo desconhecido; dados pessoais com `toString` mascarado.
- `UserDataHasher` (T3): normaliza e faz SHA-256 nas regras da Meta; campo vazio ou inválido fica fora (nunca o hash de ""); telefone sem DDD é descartado.
- `WebhookSource` + `HotmartSource` + `CanonicalEvent` (T4): adaptador da Hotmart. Hottok em tempo constante (só o header vale); D6 para a chave; payload gravável por lista de permitidos; `WARN` sem dado pessoal quando a compra chega sem e-mail e telefone (D7).
- `InboundEventRepository` (T5): upsert com `RETURNING id, received_count`. `payload` = `source` (sem dado pessoal) + `user_data` (só hash) + `custom_data`.
- `WebhookController` (T6): `POST /webhooks/{source}` → 404 / 401 / 400 / 200. Não conhece nenhuma plataforma; o log só tem identificadores.
- `LogPrivacyTest` (T7): nenhum caminho do endpoint loga dado pessoal ou segredo.
- **Mutation testing (PIT 1.30.2)** nas classes de lógica pura (`UserDataHasher`, `HotmartSource`, `HotmartWebhook`): 97% dos mutantes mortos. Os 3 restantes são falso alarme: `name()` é testado pelo `WebhookControllerTest` (fora do escopo do PIT) e trocar o `toString` mascarado por `""` também não vaza nada.
- `MetaProperties` (J1): `META_PIXEL_ID` (só dígitos), `META_ACCESS_TOKEN` (segredo), `META_API_VERSION` (padrão `v26.0`), `META_TEST_EVENT_CODE` (opcional). Sem pixel ou token, não sobe. Nos testes: pixel `1234567890`, token `TOKEN_DE_TESTE`.
- `MetaEventMapper` + `ClaimedEvent` (J2): linha gravada → corpo da CAPI (`event_time` em segundos, `event_id`, `action_source=website` provisório, `user_data` copiado sem refazer hash, `test_event_code` só no modo de teste). No PIT: 100% dos mutantes mortos.
- `MetaClient` + `MetaResponseClassifier` (J3): POST `/{versão}/{pixel}/events`, token no header `Authorization`, timeout `hub.meta.timeout` (10s). Classifica em `OK` / `EVENT_ERROR` / `TRANSIENT` / `CREDENTIAL` com as respostas reais do J0; `error` leva códigos + `fbtrace_id`, nunca o token. Testado contra servidor HTTP local. Classificador no PIT: 0 mutantes vivos.
- `DeliveryRepository` (J4): `claimDue` (`FOR UPDATE SKIP LOCKED`, exige transação aberta, ignora `event_time` velho), `markSent/Retry/Failed` (só em linha `PENDING`; senão lança exceção), `expireOverdue` (PENDING/FAILED velhos → EXPIRED), `requeueFailed` (runbook). `ClaimedEvent` ganhou `attempts`.
- `MetaDeliveryJob` + `MetaDeliveryScheduler` (J5): a cada 60s (`hub.meta.job.delay`), expira o velho, pega até 50, manda, marca; lote recusado por erro de evento → um por um (E12); backoff 1m/5m/30m/2h/12h e depois FAILED; credencial → fica PENDING sem gastar tentativa. **Desligado nos testes** (`hub.meta.job.enabled=false` em `src/test/resources/config/`; vale também para o run App). `MetaDeliveryJobTest` roda ponta a ponta com Meta falsa.
- Log do job (J6): `nenhumCaminhoDoJobLogaTokenHashOuPayload` no `MetaDeliveryJobTest` passa por todos os caminhos do J5 e confere que o log não tem token, hash nem corpo enviado. Testado com vazamento de propósito: ele pega.
- Health e runbook (J6.5): `MetaDeliveryHealthIndicator` deixa `/actuator/health` em `DOWN` (503) com `FAILED` ou `PENDING` atrasado há mais de 1 h. De fora, só `status` (`show-details=never`). `docs/runbook-reenvio.md`: listar → ler `last_error` → corrigir → reenviar → conferir; os blocos SQL dele rodam no `MetaDeliveryJobTest`.
- **J7 feito (30/11/2026):** webhook → job → Test Events real, `SENT` e Compra visível com 8 chaves de usuário. Detalhes em `estudo-integracoes.md`. O código de teste muda: com o velho, a Meta responde 200 mas o evento não aparece.
- **Conta Meta do dev restrita desde 2021** (sem contestação): ele não gera token. **J0 feito** com o portfólio de uma parceira: dataset de teste `1818879839377067`. Token em `~/.config/conversion-hub/meta.env` (fora do repo, `chmod 600`; carregar com `set -a; . ~/.config/conversion-hub/meta.env; set +a`, nunca imprimir). O código de teste muda: pegar na aba Eventos de teste.
- Run configs Maven em `.run/`: **App** (`spring-boot:test-run`, sobe o Postgres sozinho) e **Testes**.

## Decisões
`docs/decisoes.md`: oferta, MVP enxuto (Hotmart → Meta, uma tabela), site do
serviço separado do portfólio, layout A escolhido (`docs/design/`). Leia antes de propor escopo.

## Estudo
`docs/estudo-mercado.md`: demanda, concorrência (Utmify, Stape...) e onde se diferenciar.
`docs/estudo-integracoes.md`: plataformas, contratos de Meta CAPI / Google, webhooks
de origem e desenho de idempotência + retry. Atenção: o Google agora é a
**Data Manager API** (`events.ingest`), não a Google Ads API, que está bloqueada
para novos usuários de import offline desde 15/06/2026.

## Regras e plano
`docs/regras-do-jogo.md`: leilão, evento, match, deduplicação, hash, 7 dias, LGPD
e webhook. Leia antes de mexer em webhook ou na CAPI.
`docs/plano-endpoint-hotmart.md`: tarefas T0–T7 do endpoint, com critério de aceite.
`docs/backlog.md`: ideias decididas para depois do MVP (B1: reprocessar com JSON cifrado por 7 dias).

## Próximo passo
Plano do job em `docs/plano-job-capi.md`. J0 a J7 feitos. Próximo: **J8** (canário diário) e decidir a **E2**.
E1 fechada: `website` (J0). Classificação de erro do J3 já tem as respostas reais em `estudo-integracoes.md`.
Atenção à **E2**: se o cliente já usa a CAPI nativa da Hotmart, a venda conta 2 vezes.

Porta: fica na 5432 (padrão), por decisão. Ela é a mesma do Postgres do
jaja-news-ia, então os dois não sobem juntos: pare um antes de subir o outro
(`docker stop jaja-news-ia-postgres-1` / `docker compose down`).

## Rodar
- Mutation testing: `./mvnw test-compile org.pitest:pitest-maven:mutationCoverage` → `target/pit-reports/index.html`. Ao criar classe de lógica nova, acrescentá-la (e o teste) no `<configuration>` do plugin no `pom.xml`.
- Testar à mão: `curl -X POST localhost:8080/webhooks/hotmart -H 'X-Hotmart-Hottok: HOTTOK_DE_TESTE' -H 'Content-Type: application/json' --data-binary @src/test/resources/fixtures/hotmart/purchase-approved.json`
- `docker compose up -d` (Postgres local)
- `HOTMART_HOTTOK`, `META_PIXEL_ID` e `META_ACCESS_TOKEN` no ambiente para `spring-boot:run` (o run **App** do IntelliJ já usa o valor de teste)
- `./mvnw test`
