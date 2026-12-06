package university.innopolis.thesis.benchmark;

import university.innopolis.thesis.benchmark.model.ConcurrencyModel;
import university.innopolis.thesis.benchmark.model.PlatformThreadModel;
import university.innopolis.thesis.benchmark.model.VirtualThreadModel;

import java.util.Arrays;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Available concurrency models: name and how to build the model from {@link Args}.
 */
public enum ModelKind {

    PLATFORM(PlatformThreadModel.NAME, args -> new PlatformThreadModel(args.poolSize())),
    VIRTUAL(VirtualThreadModel.NAME, args -> new VirtualThreadModel());

    private final String name;
    private final Function<Args, ConcurrencyModel> factory;

    ModelKind(String name, Function<Args, ConcurrencyModel> factory) {
        this.name = name;
        this.factory = factory;
    }

    public ConcurrencyModel create(Args args) {
        return factory.apply(args);
    }

    public static ModelKind fromString(String name) {
        for (ModelKind kind : values()) {
            if (kind.name.equals(name)) {
                return kind;
            }
        }
        String known = Arrays.stream(values()).map(k -> k.name).collect(Collectors.joining(", "));
        throw new IllegalArgumentException("Unknown model: " + name + ". Use " + known + ".");
    }
}
