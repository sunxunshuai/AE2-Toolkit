package com.ae2toolkit.network;

import com.ae2toolkit.Ae2Toolkit;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C：指示客户端打开 ME 诊断仪界面（指定网络与初始标签页，或可访问网络列表）。
 */
public record OpenDiagnosticScreenPayload(
        boolean openGridList,
        int gridId,
        DiagnosticTab initialTab,
        String selectedKey
) implements CustomPacketPayload {

    public static final Type<OpenDiagnosticScreenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(Ae2Toolkit.MOD_ID, "open_diagnostic_screen")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, OpenDiagnosticScreenPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public OpenDiagnosticScreenPayload decode(RegistryFriendlyByteBuf buf) {
                    boolean openGridList = buf.readBoolean();
                    int gridId = buf.readVarInt();
                    DiagnosticTab tab = DiagnosticTab.byOrdinal(buf.readVarInt());
                    String selectedKey = buf.readUtf(128);
                    return new OpenDiagnosticScreenPayload(openGridList, gridId, tab, selectedKey);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buf, OpenDiagnosticScreenPayload value) {
                    buf.writeBoolean(value.openGridList);
                    buf.writeVarInt(value.gridId);
                    buf.writeVarInt(value.initialTab.ordinal());
                    buf.writeUtf(value.selectedKey == null ? "" : value.selectedKey, 128);
                }
            };

    public static OpenDiagnosticScreenPayload forGrid(int gridId, DiagnosticTab tab) {
        return new OpenDiagnosticScreenPayload(false, gridId, tab == null ? DiagnosticTab.HEALTH : tab, "");
    }

    public static OpenDiagnosticScreenPayload forCraftCpu(int gridId, String cpuKey) {
        return new OpenDiagnosticScreenPayload(false, gridId, DiagnosticTab.CRAFT, cpuKey == null ? "" : cpuKey);
    }

    public static OpenDiagnosticScreenPayload forGridList() {
        return new OpenDiagnosticScreenPayload(true, -1, DiagnosticTab.HEALTH, "");
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
