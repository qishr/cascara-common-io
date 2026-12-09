// # License & Terms
//
// This file is part of **Cascara**.
//
// **Cascara** is free software: you can redistribute it and/or modify
// it under the terms of the GNU General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU General Public License for more details.
//
// You should have received a copy of the GNU General Public License
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//
// ---
//
// ## Special Runtime Exception
//
// As a special exception, the copyright holders of this library give you
// permission to link this library with independent modules to produce an
// executable, regardless of the license terms of these independent modules,
// and to copy and distribute the resulting executable under terms of your
// choice, provided that you also meet, for each linked independent module,
// the terms and conditions of the license of that module.
//
// An independent module is a module which is not derived from or based on
// this library. If you modify this library, you may extend this exception
// to your version of the library, but you are not obligated to do so. If
// you do not wish to do so, delete this exception statement from your
// version.


package io.github.qishr.cascara.common.content.type;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import io.github.qishr.cascara.common.annotation.SingletonInitializer;
import io.github.qishr.cascara.common.text.TextualTable;
import io.github.qishr.cascara.common.diagnostic.report.NoOpReporter;
import io.github.qishr.cascara.common.diagnostic.report.Reporter;
import io.github.qishr.cascara.common.diagnostic.Diagnostic.Level;
import io.github.qishr.cascara.common.diagnostic.message.GenericMessage;
import io.github.qishr.cascara.common.util.Cascara;
import io.github.qishr.cascara.common.util.ContentType;
import io.github.qishr.cascara.common.util.ContentTypeResolver;
import io.github.qishr.cascara.lang.yaml.processor.YamlSerializer;

public class ContentTypeStore implements ContentTypeResolver {

    private static final Reporter REPORTER = Reporter.forClass(ContentTypeStore.class);

    private static final Path registryPath = Cascara.get().getContentTypesPath();

    private ContentTypeRegistry contentTypeRegistry;

    private ContentTypeStore() {}

    @SingletonInitializer
    private void init() {
        REPORTER.debug("init");
        YamlSerializer serializer = new YamlSerializer();
        serializer.setProviderFactoryEnabled(false);
        serializer.setHeuristicMatchEnabled(false);

        // TODO: Remove this
        // serializer.setReporter(REPORTER);

        if (Files.exists(registryPath)) {
            String yamlContent;
            try {
                yamlContent = Files.readString(registryPath);
                REPORTER.trace("deserializing registry");
                contentTypeRegistry = serializer.fromString(yamlContent, ContentTypeRegistry.class);
                REPORTER.trace("deserialize done");
            } catch (IOException e) {
                throw new ContentTypeException(e, ContentTypeMessage.REGISTRY_READ_ERROR);
            }
        } else {
            contentTypeRegistry = new ContentTypeRegistry();
        }
    }

    @Override
    public ContentType resolve(String type) {
        ContentType contentType = resolveUsing(contentTypeRegistry.getRecords(), type);
        if (contentType != null) {
            return contentType;
        }
        return contentType;
    }

    @Override
    public List<ContentType> getAll() {
        return contentTypeRegistry.getRecords();
    }

    @Override
    public void addAll(Collection<? extends ContentType> contentTypes) {
        List<ContentType> allContentTypes = new ArrayList<>(contentTypeRegistry.getRecords());
        for (ContentType type : contentTypes) {
            allContentTypes.add(type);
        }
        normalizeAndPersist(allContentTypes);
    }

    @Override
    public void add(ContentType contentType) {
        List<ContentType> allContentTypes = new ArrayList<>(contentTypeRegistry.getRecords());
        allContentTypes.add(contentType);
        normalizeAndPersist(allContentTypes);
    }

    //
    // Private Methods
    //

    private ContentType resolveUsing(Collection<ContentType> contentTypes, String type) {
        for (ContentType contentType : contentTypes) {
            if (contentType.getCanonicalId().equals(type)
                || contentType.getName().equalsIgnoreCase(type)
                || contentType.getMimeTypes().contains(type)
                || contentType.getSuffixes().contains(type)
            ){
                return contentType;
            }
        }
        return null;
    }

    private void normalizeAndPersist(List<ContentType> allContentTypes) {
        YamlSerializer serializer = new YamlSerializer();
        ContentTypeNormalizer normalizer = new ContentTypeNormalizer();

        List<MergedContentType> types = normalizer.normalize(allContentTypes);
        reconcile(types, contentTypeRegistry);

        debugOutputTypes(contentTypeRegistry.getRecords());

        String yamlContent = serializer.toString(contentTypeRegistry);
        try {
            Files.createDirectories(registryPath.getParent());
            Files.writeString(registryPath, yamlContent);
        } catch (IOException e) {
            e.printStackTrace();
            throw new ContentTypeException(e, ContentTypeMessage.REGISTRY_UPDATE_ERROR);
        }
    }

    public void reconcile(List<MergedContentType> types, ContentTypeRegistry registry) {
        List<ContentType> updated = new ArrayList<>();

        for (MergedContentType group : types) {

            ContentType match = findMatch(group, registry);

            if (match != null) {
                // Reuse canonical ID and name
                group.setCanonicalId(match.getCanonicalId());
                group.setName(match.getName());

                // Update registry record with any new MIME types or suffixes
                mergeLists(match.getMimeTypes(), group.getMimeTypes());
                mergeLists(match.getSuffixes(), group.getSuffixes());

                updated.add(match);
            } else {
                // New canonical type
                ContentType rec = new ContentType();
                rec.setCanonicalId(group.getCanonicalId());
                rec.setName(group.getName());
                // rec.moduleId = group.getModuleId(); // TODO
                rec.getMimeTypes().addAll(group.getMimeTypes());
                rec.getSuffixes().addAll(group.getSuffixes());

                updated.add(rec);
            }
        }

        // Replace registry contents
        registry.setRecords(updated);
    }

    private ContentType findMatch(
        MergedContentType group,
        ContentTypeRegistry registry
    ) {
        for (ContentType rec : registry.getRecords()) {

            // Strong match: identical MIME sets
            if (rec.getMimeTypes().containsAll(group.getMimeTypes()) &&
                group.getMimeTypes().containsAll(rec.getMimeTypes())) {
                return rec;
            }

            // Weak match: any MIME overlap
            for (String mime : group.getMimeTypes()) {
                if (rec.getMimeTypes().contains(mime)) {
                    return rec;
                }
            }

            // Weak match: any suffix overlap
            for (String suf : group.getSuffixes()) {
                if (rec.getSuffixes().contains(suf)) {
                    return rec;
                }
            }
        }
        return null;
    }

    private void mergeLists(List<String> target, Set<String> source) {
        for (String item : source) {
            if (!target.contains(item)) {
                target.add(item);
            }
        }
    }

    //
    // Diagnostics
    //

    public void debugOutputTypes(List<ContentType> types) {
        if (REPORTER.getLevel().includes(Level.DEBUG)) {
            TextualTable table = new TextualTable();
            table.addColumn("Canonical ID");
            table.addColumn("Name");
            for (ContentType type : types) {
                table.addRow(type.getCanonicalId(), type.getName());
            }
            try (StringWriter writer = new StringWriter()){
                table.render(writer);
                REPORTER.debug("Canonical Content Types\n" + writer.toString());
            } catch (Exception e) {
                REPORTER.error(GenericMessage.IO_ERROR, "Failed to write debug output: " + e.getMessage());
            }
        }
    }
}
