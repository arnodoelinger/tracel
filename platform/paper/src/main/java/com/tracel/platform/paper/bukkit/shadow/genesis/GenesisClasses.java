package com.tracel.platform.paper.bukkit.shadow.genesis;

import com.tracel.platform.paper.bukkit.server.ServerClass;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static java.lang.classfile.ClassFile.ACC_FINAL;
import static java.lang.classfile.ClassFile.ACC_PRIVATE;
import static java.lang.classfile.ClassFile.ACC_PROTECTED;
import static java.lang.classfile.ClassFile.ACC_PUBLIC;
import static java.lang.constant.ConstantDescs.CD_boolean;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_void;
import static java.lang.constant.ConstantDescs.INIT_NAME;

/**
 * Server classes that have to be extended, which takes writing their bytes at runtime:
 * nothing of the server is there to compile against.
 */
final class GenesisClasses {
    private static final String CHUNK = "net.minecraft.world.level.chunk.TracelGenesisChunk";
    private static final String HOLDER = "net.minecraft.server.level.TracelGenesisHolder";

    private GenesisClasses() { }

    /**
     * A chunk that keeps to itself: a block of a village in it is not told to the world.
     */
    static Constructor<?> chunk(Constructor<?> proto) throws ReflectiveOperationException {
        ClassDesc base = desc(proto.getDeclaringClass());
        ClassDesc state = ClassDesc.of(ServerClass.BLOCK_STATE.getClassName());
        ClassDesc points = ClassDesc.of(ServerClass.POI_TYPES.getClassName());
        MethodTypeDesc set = MethodTypeDesc.of(state, ClassDesc.of(ServerClass.BLOCK_POS.getClassName()), state, CD_int);
        MethodTypeDesc isPoint = MethodTypeDesc.of(CD_boolean, state);
        MethodTypeDesc init = MethodTypeDesc.of(
                CD_void,
                Arrays.stream(proto.getParameterTypes()).map(GenesisClasses::desc).toArray(ClassDesc[]::new)
        );
        return define(CHUNK, proto.getDeclaringClass(), type -> type
                .withMethodBody(INIT_NAME, init, ACC_PUBLIC, code -> {
                    code.aload(0);
                    for (int i = 1; i <= init.parameterCount(); i++) code.aload(i);
                    code.invokespecial(base, INIT_NAME, init).return_();
                })
                .withMethodBody("setBlockState", set, ACC_PUBLIC, code -> {
                    code.aload(0).aload(1).aload(2).iload(3).invokespecial(base, "setBlockState", set).astore(4);
                    code.aload(4).ifThen(Opcode.IFNONNULL, known -> {
                        for (int slot : new int[]{2, 4}) {
                            known.aload(slot).invokestatic(points, "hasPoi", isPoint).ifThen(it -> it.aconst_null().areturn());
                        }
                    });
                    code.aload(4).areturn();
                })
        ).getConstructor(proto.getParameterTypes());
    }

    /**
     * A holder that has the chunk it was given, whatever it is asked for.
     */
    static Constructor<?> holder(Class<?> holder, Class<?> pos, Class<?> access, Class<?> status)
            throws ReflectiveOperationException {
        ClassDesc self = ClassDesc.of(HOLDER);
        ClassDesc base = desc(holder);
        ClassDesc chunk = desc(access);
        MethodTypeDesc baseInit = MethodTypeDesc.of(CD_void, desc(pos));
        MethodTypeDesc init = MethodTypeDesc.of(CD_void, desc(pos), chunk);
        MethodTypeDesc byStatus = MethodTypeDesc.of(chunk, desc(status));
        MethodTypeDesc level = MethodTypeDesc.of(CD_int);
        MethodTypeDesc future = MethodTypeDesc.of(CD_void, desc(CompletableFuture.class));
        return define(HOLDER, holder, type -> {
            type.withField("chunk", chunk, ACC_PRIVATE | ACC_FINAL);
            type.withMethodBody(INIT_NAME, init, ACC_PUBLIC, code -> code
                    .aload(0).aload(1).invokespecial(base, INIT_NAME, baseInit)
                    .aload(0).aload(2).putfield(self, "chunk", chunk).return_());
            for (String name : new String[]{"getChunkIfPresentUnchecked", "getChunkIfPresent"}) {
                type.withMethodBody(name, byStatus, ACC_PUBLIC, code -> code.aload(0).getfield(self, "chunk", chunk).areturn());
            }
            // Moonrise answers this from a holder of its own, which this one has none of
            type.withMethodBody("getLatestChunk", MethodTypeDesc.of(chunk), ACC_PUBLIC,
                    code -> code.aload(0).getfield(self, "chunk", chunk).areturn());
            for (String name : new String[]{"getTicketLevel", "getQueueLevel"}) {
                type.withMethodBody(name, level, ACC_PUBLIC, code -> code.iconst_0().ireturn());
            }
            type.withMethodBody("addSaveDependency", future, ACC_PROTECTED, CodeBuilder::return_);
        }).getConstructor(pos, access);
    }

    // Lives in the package of its base for as long as the server runs, so a reload finds it there
    private static Class<?> define(String name, Class<?> base, Consumer<ClassBuilder> body) throws ReflectiveOperationException {
        try {
            return Class.forName(name, true, base.getClassLoader());
        } catch (ClassNotFoundException missing) {
            byte[] bytes = ClassFile.of().build(ClassDesc.of(name), type -> {
                type.withFlags(ACC_PUBLIC | ACC_FINAL).withSuperclass(desc(base));
                body.accept(type);
            });
            return MethodHandles.privateLookupIn(base, MethodHandles.lookup()).defineClass(bytes);
        }
    }

    private static ClassDesc desc(Class<?> type) {
        return type.describeConstable().orElseThrow();
    }
}
