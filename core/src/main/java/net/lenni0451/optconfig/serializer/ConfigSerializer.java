package net.lenni0451.optconfig.serializer;

import net.lenni0451.optconfig.ConfigLoader;
import net.lenni0451.optconfig.ConfigOptions;
import net.lenni0451.optconfig.annotations.OptConfig;
import net.lenni0451.optconfig.exceptions.InvalidSerializedObjectException;
import net.lenni0451.optconfig.exceptions.OutdatedClassVersionException;
import net.lenni0451.optconfig.index.diff.ConfigDiff;
import net.lenni0451.optconfig.index.types.ConfigIndex;
import net.lenni0451.optconfig.index.types.ConfigOption;
import net.lenni0451.optconfig.index.types.SectionIndex;
import net.lenni0451.optconfig.serializer.info.DeserializerInfo;
import net.lenni0451.optconfig.serializer.info.SerializerInfo;
import net.lenni0451.optconfig.utils.YamlUtils;
import org.jetbrains.annotations.ApiStatus;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.Tag;

import javax.annotation.Nullable;
import java.lang.reflect.Type;
import java.util.*;

import static net.lenni0451.optconfig.utils.ReflectionUtils.unsafeCast;

@ApiStatus.Internal
public class ConfigSerializer {

    public static <C> ConfigDiff deserializeSection(final ConfigLoader<C> configLoader, @Nullable final C configInstance, final SectionIndex sectionIndex, @Nullable final Object sectionInstance, final Map<String, Object> values, final boolean reload, ConfigDiff configDiff) {
        if (sectionIndex instanceof ConfigIndex) {
            boolean migrated = runMigration(configLoader, (ConfigIndex) sectionIndex, values);
            configDiff = ConfigDiff.diff(sectionIndex, values, migrated);
        }

        for (ConfigOption option : sectionIndex.getOptions()) {
            if (!values.containsKey(option.getName())) continue;
            if (reload && !option.isReloadable()) continue; //Skip not reloadable options, but only if it's a reload operation
            try {
                Object value = values.get(option.getName());
                Object optionValue = option.getFieldAccess().getValue(sectionInstance);
                Class<?> optionType = option.getFieldAccess().getType();
                Type optionGenericType = option.getFieldAccess().getGenericType();
                if (sectionIndex.getSubSections().containsKey(option)) {
                    deserializeSection(configLoader, configInstance, sectionIndex.getSubSections().get(option), optionValue, unsafeCast(value), reload, configDiff.getSubSections().get(option.getName()));
                } else {
                    ConfigTypeSerializer<?> typeSerializer = option.createTypeSerializer(configLoader);
                    Object deserializedValue = typeSerializer.deserialize(new DeserializerInfo(configInstance, sectionInstance, configLoader.getTypeSerializers(), optionType, optionGenericType, optionValue, value));
                    if (option.getValidator() != null) deserializedValue = option.getValidator().invoke(sectionInstance, deserializedValue);
                    verifyFieldType(option, deserializedValue);
                    option.getFieldAccess().setValue(sectionInstance, deserializedValue);
                }
            } catch (Throwable t) {
                configLoader.getConfigOptions().getDeserializerExceptionHandler().tryHandle(option.getName(), t);
                //Add the invalid key to the diff
                //The merger will replace the invalid value with the default value
                configDiff.getInvalidKeys().add(option.getName());
            }
        }
        return configDiff;
    }

    private static void verifyFieldType(final ConfigOption option, final Object deserializedValue) {
        Class<?> expectedType = option.getFieldAccess().getType();
        if (deserializedValue == null) {
            if (expectedType.isPrimitive()) {
                throw new InvalidSerializedObjectException(expectedType, null);
            }
            return;
        }
        if (expectedType == boolean.class) expectedType = Boolean.class;
        else if (expectedType == byte.class) expectedType = Byte.class;
        else if (expectedType == short.class) expectedType = Short.class;
        else if (expectedType == char.class) expectedType = Character.class;
        else if (expectedType == int.class) expectedType = Integer.class;
        else if (expectedType == long.class) expectedType = Long.class;
        else if (expectedType == float.class) expectedType = Float.class;
        else if (expectedType == double.class) expectedType = Double.class;
        if (!expectedType.isInstance(deserializedValue)) {
            throw new InvalidSerializedObjectException(expectedType, deserializedValue);
        }
    }

    private static boolean runMigration(final ConfigLoader<?> configLoader, final ConfigIndex configIndex, final Map<String, Object> values) {
        int latestVersion = configIndex.getVersion();
        int currentVersion = (int) values.getOrDefault(OptConfig.CONFIG_VERSION_OPTION, OptConfig.DEFAULT_VERSION);
        if (currentVersion > latestVersion) {
            //The config file has a newer version than the application
            //Downgrading is not supported
            throw new OutdatedClassVersionException(currentVersion, latestVersion);
        } else if (currentVersion < latestVersion) {
            ConfigIndex.Migrator migrator = configIndex.searchMigrator(configLoader, currentVersion, latestVersion);
            migrator.instance().migrate(currentVersion, values);
            return true;
        }
        return false;
    }

    public static <C> MappingNode serializeSection(final ConfigLoader<C> configLoader, final Map<ConfigOption, Object> defaultValues, @Nullable final C configInstance, final SectionIndex sectionIndex, @Nullable final Object sectionInstance) {
        ConfigOptions options = configLoader.getConfigOptions();
        List<NodeTuple> section = new ArrayList<>();
        MappingNode rootNode = new MappingNode(Tag.MAP, section, DumperOptions.FlowStyle.BLOCK);
        for (String optionName : sectionIndex.getOptionsOrder()) {
            ConfigOption option = sectionIndex.getOption(optionName);
            if (option == null) throw new IllegalStateException("Section index is desynchronized with options order");
            Object optionValue = option.getFieldAccess().getValue(sectionInstance);
            Class<?> optionType = option.getFieldAccess().getType();
            Type optionGenericType = option.getFieldAccess().getGenericType();
            NodeTuple tuple;
            if (sectionIndex.getSubSections().containsKey(option)) {
                MappingNode subSection = serializeSection(configLoader, defaultValues, configInstance, sectionIndex.getSubSections().get(option), optionValue);
                tuple = new NodeTuple(configLoader.getYaml().represent(option.getName()), subSection);
            } else {
                if (option.isHidden() && options.getDefaultValueComparator().test(defaultValues.get(option), optionValue)) {
                    //Hidden options with their default value should not be saved
                    continue;
                }
                ConfigTypeSerializer<?> typeSerializer = option.createTypeSerializer(configLoader);
                Object deserializedValue = optionValue;
                if (option.getValidator() != null) deserializedValue = option.getValidator().invoke(sectionInstance, deserializedValue);
                tuple = new NodeTuple(
                        configLoader.getYaml().represent(option.getName()),
                        configLoader.getYaml().represent(typeSerializer.serialize(new SerializerInfo(configInstance, sectionInstance, configLoader.getTypeSerializers(), optionType, optionGenericType, deserializedValue)))
                );
            }
            if (!section.isEmpty() && options.isSpaceBetweenOptions()) YamlUtils.appendComment(tuple, options.getCommentSpacing(), "\n");
            YamlUtils.appendComment(tuple, options.getCommentSpacing(), option.getDescription());
            if (!option.isReloadable()) {
                YamlUtils.appendComment(tuple, options.getCommentSpacing(), options.getNotReloadableComment());
                if (sectionIndex.getSubSections().containsKey(option)) {
                    YamlUtils.appendComment(tuple, options.getCommentSpacing(), options.getNotReloadableSectionComment());
                }
            }
            section.add(tuple);
        }
        if (sectionIndex instanceof ConfigIndex configIndex) {
            if (configIndex.getHeader().length > 0) {
                List<String> lines = new ArrayList<>();
                for (String line : configIndex.getHeader()) {
                    String[] parts = line.split("\n", -1);
                    int end = parts.length;
                    while (end > 0 && parts[end - 1].isEmpty()) end--;
                    if (end <= 0) end = parts.length; //If the all lines are empty assume the user wants an empty line
                    Collections.addAll(lines, Arrays.copyOfRange(parts, 0, end));
                }
                if (!lines.isEmpty()) {
                    YamlUtils.appendComment(rootNode, options.getCommentSpacing(), lines.toArray(new String[0]));
                    YamlUtils.appendComment(rootNode, options.getCommentSpacing(), "\n"); //Add an empty line after the header
                }
            }
        }
        return rootNode;
    }

}
