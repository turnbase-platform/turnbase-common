package io.turnbase.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.grpc.MethodDescriptor;
import io.grpc.ServiceDescriptor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * IMP-M0-01's central <em>Done when</em> clause: the jar contains generated client and server stubs
 * for <em>every</em> service of every committed {@code .proto}, under {@code io.turnbase.grpc}.
 *
 * <p>The expected services and RPCs are parsed out of the committed {@code .proto} rather than
 * listed here. A hard-coded list would assert that codegen produced what this test's author typed,
 * which stays green when someone adds a service to the contract and forgets everything downstream —
 * exactly the case worth catching. Parsing the source of truth means the contract growing is what
 * makes the test demand more.
 */
class GeneratedStubSurfaceTest {

  /** The committed copies; the authoritative files live in the parent repo (conventions.md §5). */
  private static final Path PROTO_ROOT = Path.of("src/main/proto/turnbase");

  /** One service, with the contract that declares it: {@code gamehost} or {@code scanworker}. */
  record Service(String contract, String name) {
    Class<?> grpcClass() throws ClassNotFoundException {
      return Class.forName("io.turnbase.grpc." + contract + ".v1." + name + "Grpc");
    }

    ServiceDescriptor descriptor() throws ReflectiveOperationException {
      return (ServiceDescriptor) grpcClass().getMethod("getServiceDescriptor").invoke(null);
    }

    @Override
    public String toString() {
      return contract + "." + name;
    }
  }

  private static final Pattern SERVICE =
      Pattern.compile("^service\\s+(\\w+)\\s*\\{", Pattern.MULTILINE);
  private static final Pattern RPC =
      Pattern.compile("^\\s*rpc\\s+(\\w+)\\s*\\(", Pattern.MULTILINE);

  private static String protoSource(String contract) throws IOException {
    Path proto = PROTO_ROOT.resolve(contract).resolve("v1").resolve(contract + ".proto");
    assertThat(proto)
        .as("the committed proto copy; refresh it with the parent's scripts/sync-proto.sh")
        .exists();
    return Files.readString(proto, StandardCharsets.UTF_8);
  }

  /** Every service of every contract — the set every assertion below is driven by. */
  static List<Service> declaredServices() throws IOException {
    List<Service> services = new ArrayList<>();
    try (Stream<Path> contracts = Files.list(PROTO_ROOT)) {
      for (Path contract : contracts.sorted().toList()) {
        String name = contract.getFileName().toString();
        List<Service> declared =
            SERVICE
                .matcher(protoSource(name))
                .results()
                .map(m -> new Service(name, m.group(1)))
                .toList();
        assertThat(declared)
            .as("no service found in %s — the parse is wrong, not the contract", name)
            .isNotEmpty();
        services.addAll(declared);
      }
    }
    return services;
  }

  @Test
  @DisplayName("the protos declare exactly the services the protocol documents describe")
  void declaresTheDocumentedServices() throws IOException {
    assertThat(declaredServices())
        .extracting(Service::toString)
        .containsExactly(
            "gamehost.GameHostService",
            "gamehost.GameHostRegistryService",
            "scanworker.ScanWorkerService");
  }

  @ParameterizedTest(name = "{0} has a server base class")
  @MethodSource("declaredServices")
  @DisplayName("every service gets a server-side base class")
  void everyServiceHasServerStub(Service service) {
    assertThatCode(
            () -> Class.forName(service.grpcClass().getName() + "$" + service.name() + "ImplBase"))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest(name = "{0} has blocking, async and future client stubs")
  @MethodSource("declaredServices")
  @DisplayName("every service gets all three client stub flavours")
  void everyServiceHasClientStubs(Service service) throws Exception {
    Class<?> grpcClass = service.grpcClass();

    // A unary-only service gets all three; a service with a streaming RPC still gets
    // newStub, and grpc-java omits neither factory, so all three are required.
    assertThat(grpcClass.getMethod("newStub", io.grpc.Channel.class)).isNotNull();
    assertThat(grpcClass.getMethod("newBlockingStub", io.grpc.Channel.class)).isNotNull();
    assertThat(grpcClass.getMethod("newFutureStub", io.grpc.Channel.class)).isNotNull();
  }

  @ParameterizedTest(name = "{0} exposes every rpc declared for it")
  @MethodSource("declaredServices")
  @DisplayName("no RPC is silently dropped between the proto and the service descriptor")
  void everyRpcReachesTheServiceDescriptor(Service service) throws Exception {
    String body = serviceBody(service);
    Set<String> declaredRpcs =
        RPC.matcher(body).results().map(m -> m.group(1)).collect(Collectors.toSet());
    assertThat(declaredRpcs).as("rpcs parsed from service %s", service).isNotEmpty();

    ServiceDescriptor descriptor = service.descriptor();

    Set<String> generatedRpcs =
        descriptor.getMethods().stream()
            .map(MethodDescriptor::getFullMethodName)
            // "turnbase.gamehost.v1.GameHostService/CreateSession" -> "CreateSession"
            .map(full -> full.substring(full.indexOf('/') + 1))
            .collect(Collectors.toSet());

    assertThat(generatedRpcs).containsExactlyInAnyOrderElementsOf(declaredRpcs);
  }

  @ParameterizedTest(name = "{0} keeps the proto package on the wire")
  @MethodSource("declaredServices")
  @DisplayName("the wire name is turnbase.<contract>.v1.*, independent of the Java package")
  void wireNameIsProtoPackageNotJavaPackage(Service service) throws Exception {
    ServiceDescriptor descriptor = service.descriptor();

    // IMP-GATE-01 moved the Java package to io.turnbase.grpc.*. That must not have moved
    // the wire identity: a renamed service name is a breaking change for both peers, and
    // it would be invisible here because both sides regenerate from the same proto.
    assertThat(descriptor.getName())
        .isEqualTo("turnbase." + service.contract() + ".v1." + service.name());
  }

  @Test
  @DisplayName("generated types land under io.turnbase.grpc, per conventions.md §1")
  void generatedCodeIsUnderTheRepositoryRootPackage() throws Exception {
    for (String message : List.of("gamehost.v1.ProcessResult", "scanworker.v1.ScanResult")) {
      assertThatCode(() -> Class.forName("io.turnbase.grpc." + message))
          .as("IMP-GATE-01: the root is io.turnbase.grpc, not com.turnbase")
          .doesNotThrowAnyException();
    }
  }

  private static String serviceBody(Service service) throws IOException {
    String source = protoSource(service.contract());
    Matcher m = Pattern.compile("service\\s+" + service.name() + "\\s*\\{").matcher(source);
    assertThat(m.find()).as("service %s present in the proto", service).isTrue();
    int depth = 0;
    int start = source.indexOf('{', m.start());
    for (int i = start; i < source.length(); i++) {
      char c = source.charAt(i);
      if (c == '{') {
        depth++;
      } else if (c == '}') {
        depth--;
        if (depth == 0) {
          return source.substring(start + 1, i);
        }
      }
    }
    throw new AssertionError("unbalanced braces in service " + service);
  }
}
