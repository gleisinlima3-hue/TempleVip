TEMPLEVIP 2.4.0 - PROJETO PARA COMPILAR NO GITHUB

COMPILAR PELO GITHUB (sem instalar Java no celular):
1. Crie um repositorio vazio no GitHub.
2. Extraia este ZIP e envie TODO o conteudo para a raiz do repositorio, mantendo src/ e .github/.
3. Abra a aba Actions. O workflow "Compilar TempleVIP" roda automaticamente em push; tambem pode usar Run workflow.
4. Aguarde ficar verde. Abra a execucao e baixe o artefato "TempleVIP-jar".
5. Extraia o ZIP do artefato e coloque TempleVIP-2.4.0.jar em plugins/ do servidor Paper. Reinicie.

REQUISITOS DEFINIDOS NO PROJETO: Java 25, Paper API 26.3, LuckPerms API 5.4. PlaceholderAPI e opcional.

ESTRUTURA: build.gradle.kts, settings.gradle.kts, src/main/java, src/main/resources e .github/workflows/build.yml. Nao envie apenas a pasta src.

TAGS: vip_couro, vip_ferro, vip_ouro, vip_ametista, vip_temple. Tags cosmeticas sem grupo LuckPerms: vip_natal, vip_gl, vip_criador, vip_terra, vip_nether, vip_oceano, vip_celestial. Veja src/main/resources/config.yml para cores, glifos e fogos.

ATENCAO: este ZIP e o codigo-fonte para o GitHub Actions compilar; nao e um JAR pronto. Teste primeiro em servidor de homologacao e mantenha backup do plugin/configuracoes anteriores.
