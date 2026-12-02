/*
 * Copyright 2002-2019 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.integration.json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.TypeVariable;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.BeanClassLoaderAware;
import org.springframework.core.ResolvableType;
import org.springframework.integration.mapping.support.JsonHeaders;
import org.springframework.integration.support.json.JsonObjectMapper;
import org.springframework.integration.support.json.JsonObjectMapperProvider;
import org.springframework.integration.transformer.AbstractTransformer;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.util.Assert;
import org.springframework.util.ClassUtils;

/**
 * Transformer implementation that converts a JSON string payload into an instance of the
 * provided target Class. By default this transformer uses
 * {@linkplain org.springframework.integration.support.json.JsonObjectMapperProvider}
 * factory to get an instance of Jackson 1 or Jackson 2 JSON-processor
 * {@linkplain JsonObjectMapper} implementation depending on the jackson-databind or
 * jackson-mapper-asl libs on the classpath. Any other {@linkplain JsonObjectMapper}
 * implementation can be provided.
 * <p>Since version 3.0, you can omit the target class and the target type can be
 * determined by the {@link JsonHeaders} type entries - including the contents of a
 * one-level container or map type.
 * <p>The type headers can be classes or fully-qualified class names.
 *
 * @author Mark Fisher
 * @author Artem Bilan
 *
 * @see JsonObjectMapper
 * @see org.springframework.integration.support.json.JsonObjectMapperProvider
 *
 * @since 2.0
 */
public class JsonToObjectTransformer extends AbstractTransformer implements BeanClassLoaderAware {

	private static final List<String> DEFAULT_TRUSTED_PACKAGES =
			Arrays.asList(
					"java.util",
					"java.lang",
					"org.springframework.messaging.support",
					"org.springframework.integration.support",
					"org.springframework.integration.message",
					"org.springframework.integration.store"
			);

	private final ResolvableType targetType;

	private final JsonObjectMapper<?, ?> jsonObjectMapper;

	private final Set<String> trustedPackages = new LinkedHashSet<>(DEFAULT_TRUSTED_PACKAGES);

	private ClassLoader classLoader;

	public JsonToObjectTransformer() {
		this((Class<?>) null);
	}

	public JsonToObjectTransformer(@Nullable Class<?> targetClass) {
		this(ResolvableType.forClass(targetClass));
	}

	/**
	 * Construct an instance based on the provided {@link ResolvableType}.
	 * @param targetType the {@link ResolvableType} to use.
	 * @since 5.2
	 */
	public JsonToObjectTransformer(ResolvableType targetType) {
		this(targetType, null);
	}

	public JsonToObjectTransformer(@Nullable JsonObjectMapper<?, ?> jsonObjectMapper) {
		this((Class<?>) null, jsonObjectMapper);
	}

	public JsonToObjectTransformer(@Nullable Class<?> targetClass, @Nullable JsonObjectMapper<?, ?> jsonObjectMapper) {
		this(ResolvableType.forClass(targetClass), jsonObjectMapper);
	}

	/**
	 * Construct an instance based on the provided {@link ResolvableType} and {@link JsonObjectMapper}.
	 * @param targetType the {@link ResolvableType} to use.
	 * @param jsonObjectMapper  the {@link JsonObjectMapper} to use.
	 * @since 5.2
	 */
	public JsonToObjectTransformer(ResolvableType targetType, @Nullable JsonObjectMapper<?, ?> jsonObjectMapper) {
		Assert.notNull(targetType, "'targetType' must not be null");
		this.targetType = targetType;
		this.jsonObjectMapper = (jsonObjectMapper != null) ? jsonObjectMapper : JsonObjectMapperProvider.newInstance();
	}

	@Override
	public void setBeanClassLoader(ClassLoader classLoader) {
		this.classLoader = classLoader;
		if (this.jsonObjectMapper instanceof BeanClassLoaderAware) {
			((BeanClassLoaderAware) this.jsonObjectMapper).setBeanClassLoader(classLoader);
		}
	}

	/**
	 * Specify the packages to trust when a target type is resolved from the request
	 * message {@link JsonHeaders} type id headers. By default, only the Spring messaging
	 * and integration packages (plus {@code java.lang} and {@code java.util}) are trusted,
	 * so a type resolved from an untrusted package is rejected to prevent deserialization
	 * of arbitrary, potentially dangerous classes supplied by an untrusted source. Add your
	 * own application packages here to allow them, or use {@code "*"} to trust all packages
	 * (not recommended when the type id headers may come from an untrusted source). This
	 * restriction does not apply to a type configured explicitly via the constructor.
	 * @param trustedPackages the trusted Java packages for deserialization.
	 */
	public void setTrustedPackages(String... trustedPackages) {
		for (String trustedPackage : trustedPackages) {
			if ("*".equals(trustedPackage)) {
				this.trustedPackages.clear();
				break;
			}
			else {
				this.trustedPackages.add(trustedPackage);
			}
		}
	}

	@Override
	public String getComponentType() {
		return "json-to-object-transformer";
	}

	@Override
	protected Object doTransform(Message<?> message) {
		MessageHeaders headers = message.getHeaders();
		boolean removeHeaders = false;
		ResolvableType valueType = obtainResolvableTypeFromHeadersIfAny(headers);

		if (valueType != null) {
			// The target type was resolved from the (potentially untrusted) JsonHeaders
			// type id headers, so it must be restricted to the trusted packages.
			assertTrustedPackages(valueType);
			removeHeaders = true;
		}
		else {
			valueType = this.targetType;
		}

		Object result;
		try {
			result = this.jsonObjectMapper.fromJson(message.getPayload(), valueType);

		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}

		if (removeHeaders) {
			return getMessageBuilderFactory()
					.withPayload(result)
					.copyHeaders(headers)
					.removeHeaders(JsonHeaders.HEADERS.toArray(new String[0]))
					.build();
		}
		else {
			return result;
		}
	}

	private void assertTrustedPackages(ResolvableType valueType) {
		Class<?> rawClass = valueType.getRawClass();
		if (rawClass != null) {
			Package typePackage = rawClass.getPackage();
			String packageName = (typePackage != null) ? typePackage.getName() : "";
			if (!isTrustedPackage(packageName)) {
				throw new IllegalArgumentException("The class '" + rawClass.getName() +
						"' is not in the trusted packages: " + this.trustedPackages + ". " +
						"If you believe this class is safe to deserialize, add its package via " +
						"'setTrustedPackages()', or use '*' to trust all packages " +
						"(not recommended when the type id headers may come from an untrusted source).");
			}
		}
		for (ResolvableType generic : valueType.getGenerics()) {
			// Unresolved type variables are declared by the class itself, not supplied via headers;
			// a self-referencing bound (e.g. 'E extends Enum<E>') would otherwise recurse endlessly.
			if (!(generic.getType() instanceof TypeVariable)) {
				assertTrustedPackages(generic);
			}
		}
	}

	private boolean isTrustedPackage(String packageName) {
		if (this.trustedPackages.isEmpty()) {
			return true;
		}
		for (String trustedPackage : this.trustedPackages) {
			if (packageName.equals(trustedPackage) ||
					(!packageName.equals("java.util.logging") && packageName.startsWith(trustedPackage + "."))) {
				return true;
			}
		}
		return false;
	}

	@Nullable
	private ResolvableType obtainResolvableTypeFromHeadersIfAny(MessageHeaders headers) {
		Object valueType = headers.get(JsonHeaders.RESOLVABLE_TYPE);
		Object typeIdHeader = headers.get(JsonHeaders.TYPE_ID);
		if (!(valueType instanceof ResolvableType) && typeIdHeader != null) {
			Class<?> targetClass = getClassForValue(typeIdHeader);
			Class<?> contentClass = null;
			Class<?> keyClass = null;
			Object contentTypeHeader = headers.get(JsonHeaders.CONTENT_TYPE_ID);
			if (contentTypeHeader != null) {
				contentClass = getClassForValue(contentTypeHeader);
			}
			Object keyTypeHeader = headers.get(JsonHeaders.KEY_TYPE_ID);
			if (keyTypeHeader != null) {
				keyClass = getClassForValue(keyTypeHeader);
			}

			valueType = JsonObjectMapper.buildResolvableType(targetClass, contentClass, keyClass);
		}
		return valueType instanceof ResolvableType
				? (ResolvableType) valueType
				: null;
	}

	private Class<?> getClassForValue(Object classValue) {
		if (classValue instanceof Class<?>) {
			return (Class<?>) classValue;
		}
		else {
			try {
				return ClassUtils.forName(classValue.toString(), this.classLoader);
			}
			catch (ClassNotFoundException | LinkageError e) {
				throw new IllegalStateException(e);
			}
		}
	}

}
