package br.ufpb.jwpersonal;

import br.ufpb.jwpersonal.application.evento.NotificadorAluno;
import br.ufpb.jwpersonal.application.evento.PublicadorDeEventos;
import br.ufpb.jwpersonal.application.facade.JWPersonalTrainerFacade;
import br.ufpb.jwpersonal.application.service.*;
import br.ufpb.jwpersonal.domain.fabrica.GeradorDePlano;
import br.ufpb.jwpersonal.domain.fabrica.GeradorEmagrecimento;
import br.ufpb.jwpersonal.domain.fabrica.GeradorHipertrofia;
import br.ufpb.jwpersonal.domain.model.ObjetivoPlano;
import br.ufpb.jwpersonal.infra.seguranca.Pbkdf2SenhaHasher;
import br.ufpb.jwpersonal.infra.sqlite.*;
import br.ufpb.jwpersonal.ui.AplicacaoConsole;

import java.io.Console;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.Map;
import java.util.Scanner;

/**
 * Raiz de composição: cria os objetos e injeta as dependências.
 * Não contém regras de negócio.
 */
public class Main {

    /** Relativo à pasta de onde o programa é executado. */
    private static final String BANCO_PADRAO = "data/jw-personal-trainer.db";

    public static void main(String[] args) {
        Path banco = Path.of(args.length > 0 ? args[0] : BANCO_PADRAO);

        Console console = System.console();
        Charset charset = console != null ? console.charset() : Charset.defaultCharset();

        criarAplicacao(banco, new Scanner(System.in, charset), System.out).iniciar();
    }

    static AplicacaoConsole criarAplicacao(Path banco, Scanner scanner, PrintStream saida) {

        // Persistência: o esquema é criado antes de qualquer uso.
        var conexao = new ConexaoSQLite(banco);
        SqliteSchema.criarTabelas(conexao);

        var usuarios = new SqliteUsuarioRepository(conexao);
        var exercicios = new SqliteExercicioRepository(conexao);
        var planos = new SqlitePlanoRepository(conexao);
        var atribuicoes = new SqliteAtribuicaoRepository(conexao);
        var execucoes = new SqliteExecucaoRepository(conexao);
        var unidadeDeTrabalho = new SqliteUnidadeDeTrabalho(conexao);

        var hasher = new Pbkdf2SenhaHasher();
        var autorizador = new Autorizador();

        // Factory Method
        Map<ObjetivoPlano, GeradorDePlano> geradores = Map.of(
                ObjetivoPlano.HIPERTROFIA, new GeradorHipertrofia(),
                ObjetivoPlano.EMAGRECIMENTO, new GeradorEmagrecimento());

        // Observer
        var publicador = new PublicadorDeEventos();
        var notificador = new NotificadorAluno();
        publicador.inscrever(notificador);

        // Facade
        var facade = new JWPersonalTrainerFacade(
                new AutenticacaoService(usuarios, hasher),
                new CatalogoExerciciosService(exercicios, autorizador),
                new PrescricaoService(planos, exercicios, execucoes,
                        unidadeDeTrabalho, autorizador, geradores),
                new AtribuicaoService(atribuicoes, planos, usuarios,
                        unidadeDeTrabalho, autorizador, publicador),
                new ExecucaoService(execucoes, atribuicoes, planos,
                        unidadeDeTrabalho, autorizador),
                new ConsultaService(planos, atribuicoes, execucoes,
                        autorizador, notificador));

        new DadosDemonstracaoSQLite(usuarios, exercicios, planos, atribuicoes,
                unidadeDeTrabalho, hasher).carregarSeNecessario();

        saida.println("Banco de dados: " + banco.toAbsolutePath().normalize());

        return new AplicacaoConsole(facade, scanner, saida);
    }
}