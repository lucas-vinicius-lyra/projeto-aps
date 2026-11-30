package br.ufpb.jwpersonal;

import br.ufpb.jwpersonal.domain.model.*;
import br.ufpb.jwpersonal.infra.sqlite.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Scanner;

import static br.ufpb.jwpersonal.infra.sqlite.DadosDemonstracaoSQLite.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes de ponta a ponta: console + Facade + serviços + SQLite reais,
 * montados pela própria raiz de composição.
 */
class ConsoleIntegracaoTest {

    @TempDir
    Path pasta;

    private static final String[] ENTRAR_PERSONAL = {"1", EMAIL_PERSONAL, SENHA_PERSONAL};
    private static final String[] ENTRAR_ALUNO = {"1", EMAIL_ALUNO, SENHA_ALUNO};

    private Path banco() {
        return pasta.resolve("teste.db");
    }

    private String executar(Object... blocos) {
        StringBuilder entrada = new StringBuilder();

        for (Object bloco : blocos) {
            if (bloco instanceof String[] linhas) {
                for (String linha : linhas) {
                    entrada.append(linha).append('\n');
                }
            } else {
                entrada.append(bloco).append('\n');
            }
        }

        var bytes = new ByteArrayOutputStream();
        var saida = new PrintStream(bytes, true, StandardCharsets.UTF_8);

        Main.criarAplicacao(banco(), new Scanner(entrada.toString()), saida).iniciar();

        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static String[] linhas(String... valores) {
        return valores;
    }

    private static int ocorrencias(String texto, String trecho) {
        return (texto.length() - texto.replace(trecho, "").length()) / trecho.length();
    }

    @Test
    void quatroCasosDeUsoFuncionamEPersistemAposReiniciar() {
        String saida = executar(
                ENTRAR_PERSONAL,
                // CU01: prescrever e publicar
                linhas("6", "Plano Novo", "1", "n",
                        "1", "Treino A", "1", "1", "3", "12", "40", "4", "4", "s"),
                // CU02: revisar, aplicar dupla progressão e publicar
                linhas("7", "2", "11", "1", "", "", "", "", "12", "1", "s"),
                // CU03: atribuir duas vezes a mesma versão
                linhas("14", EMAIL_ALUNO, "2", "s", "14", EMAIL_ALUNO, "2", "s"),
                "0",
                // CU04: registrar duas vezes o mesmo treino
                ENTRAR_ALUNO,
                linhas("6", "1", "2", "3", "4", "1", "", "4", "1", "", "5", "7", "0"),
                "2");

        assertFalse(saida.contains("Erro"), saida);
        assertEquals(1, ocorrencias(saida, "Sucesso: plano atribuído"), saida);
        assertTrue(saida.contains("Já registrado: o aluno já está com esta versão ativa"));
        assertEquals(1, ocorrencias(saida, "Um novo plano de treino foi atribuído"), saida);
        assertTrue(saida.contains("Sucesso: execução registrada"));
        assertTrue(saida.contains("Nenhuma duplicidade foi criada"));

        // Reabre o banco com novos objetos.
        var conexao = new ConexaoSQLite(banco());
        var usuarios = new SqliteUsuarioRepository(conexao);
        var planos = new SqlitePlanoRepository(conexao);
        var atribuicoes = new SqliteAtribuicaoRepository(conexao);
        var execucoes = new SqliteExecucaoRepository(conexao);

        Usuario personal = usuarios.buscarPorEmail(EMAIL_PERSONAL).orElseThrow();
        Usuario aluno = usuarios.buscarPorEmail(EMAIL_ALUNO).orElseThrow();

        List<PlanoTreino> meus = planos.listarPorPersonal(personal.getId());
        assertEquals(2, meus.size());

        PlanoTreino novo = meus.stream()
                .filter(p -> p.getTitulo().equals("Plano Novo"))
                .findFirst().orElseThrow();

        VersaoPlano v1 = novo.versaoPorNumero(1);
        VersaoPlano v2 = novo.versaoPorNumero(2);
        assertEquals(EstadoVersao.ARQUIVADA, v1.getEstado());
        assertEquals(EstadoVersao.PUBLICADA, v2.getEstado());

        ItemTreino antigo = v1.getTreinos().get(0).getItens().get(0);
        ItemTreino revisado = v2.getTreinos().get(0).getItens().get(0);
        assertEquals(12, antigo.repeticoes().valor());
        assertEquals(0, new BigDecimal("40").compareTo(antigo.carga().valor()));
        assertEquals(8, revisado.repeticoes().valor());
        assertEquals(0, new BigDecimal("42").compareTo(revisado.carga().valor()));

        List<Atribuicao> historico = atribuicoes.historicoDoAluno(aluno.getId());
        assertEquals(2, historico.size());
        assertEquals(1, historico.stream().filter(Atribuicao::estaAtiva).count());
        assertEquals(1, execucoes.historicoDoAluno(aluno.getId()).size());

        // Reinício: dados presentes, sem recarga duplicada; RN04 bloqueia a correção.
        String depois = executar(
                ENTRAR_ALUNO, linhas("5", "6", "0"),
                ENTRAR_PERSONAL, linhas("13", "2", "15", EMAIL_ALUNO, "16", EMAIL_ALUNO, "0"),
                "2");

        String hoje = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        assertTrue(depois.contains(hoje + " | Treino A | Plano Novo v2"), depois);
        assertTrue(depois.contains("Nenhuma notificação desde que a aplicação foi aberta"));
        assertTrue(depois.contains("já possui execução registrada"));
        assertEquals(2, planos.listarPorPersonal(personal.getId()).size());
    }

    @Test
    void catalogoEdicaoDeRascunhoECorrecaoPelaInterface() {
        String saida = executar(
                ENTRAR_PERSONAL,
                linhas("3", "Remada", "Puxe a barra.", "https://exemplo.org/remada", "Fonte X"),
                linhas("4", "2", "", "https://exemplo.org/novo", "-"),
                // correção direta da versão publicada sem execuções: ajusta o 1º item
                linhas("13", "1", "3", "1", "2", "1", "n", "5", "", "", "4", "4"),
                // revisão, depois adiciona e remove um treino e aplica carga e volume
                linhas("7", "1", "8", "1", "1", "Treino C", "1", "2", "2", "10", "20", "4",
                        "2", "2", "0"),
                linhas("9", "1", "", "10", "1", "12", "1", "s"),
                linhas("5", "2", "s", "17", "2", "1", "1", "0"),
                "2");

        assertFalse(saida.contains("Erro"), saida);
        assertTrue(saida.contains("Sucesso: versão 1 corrigida."), saida);
        assertTrue(saida.contains("Sucesso: treino removido."), saida);
        assertTrue(saida.contains("Sucesso: versão 2 publicada"), saida);
        assertTrue(saida.contains("Sucesso: exercício inativado"), saida);
        // 40 kg + 5% = 42 kg e 5 + 1 = 6 séries
        assertTrue(saida.contains("Agachamento livre - 6 séries x 12 repetições, carga 42 kg"),
                saida);
    }

    @Test
    void entradasInvalidasNaoEncerramOSistema() {
        String saida = executar(
                linhas("abc", "9", "1", EMAIL_PERSONAL, "errada"),
                ENTRAR_PERSONAL,
                // séries, repetições e carga fora do intervalo são pedidas de novo
                linhas("6", "T", "1", "n", "1", "A", "1", "1",
                        "11", "x", "3", "0", "10", "501", "muito", "20", "4", "0"),
                linhas("14", "ninguem@jwpersonal.local", "0"),
                ENTRAR_ALUNO,
                linhas("4", "1", "31/02/2026", "01/01/2999", "4", "1", "01/01/2000", "0"),
                "2");

        assertTrue(saida.contains("E-mail ou senha inválidos."));
        assertTrue(saida.contains("As séries") || saida.contains("séries deve estar entre 1 e 10"));
        assertTrue(saida.contains("repetições deve estar entre 1 e 50"));
        assertTrue(saida.contains("carga deve estar entre 0 e 500"));
        assertTrue(saida.contains("Aluno não encontrado."));
        assertTrue(saida.contains("Data inválida."));
        assertEquals(2, ocorrencias(saida, "Data fora do período permitido."), saida);
        assertTrue(saida.contains("Prescrição cancelada."));
        assertTrue(saida.endsWith("Até logo!" + System.lineSeparator()));
    }

    @Test
    void fimDaEntradaEncerraSemExcecao() {
        String saida = executar(ENTRAR_PERSONAL, "6");

        assertTrue(saida.contains("Até logo!"));
    }
}