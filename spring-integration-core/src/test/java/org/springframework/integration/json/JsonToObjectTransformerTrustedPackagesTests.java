/*
 * Copyright 2026 the original author or authors.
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import org.springframework.core.ResolvableType;
import org.springframework.integration.mapping.support.JsonHeaders;
import org.springframework.integration.support.MessageBuilder;
import org.springframework.integration.transformer.MessageTransformationException;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.GenericMessage;

/**
 * Tests for the trusted packages restriction applied to the target type resolved from the
 * {@link JsonHeaders} type id headers of an (untrusted) request message.
 */
class JsonToObjectTransformerTrustedPackagesTests {

	@Test
	void typeIdHeaderFromUntrustedPackageIsRejected() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		Message<?> message =
				MessageBuilder.withPayload("{\"name\":\"John\"}")
						.setHeader(JsonHeaders.TYPE_ID, UntrustedPojo.class.getName())
						.build();

		assertRejected(transformer, message);
	}

	@Test
	void typeIdHeaderWithGadgetClassIsRejected() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		Message<?> message =
				MessageBuilder.withPayload("\"https://attacker.example/evil.xml\"")
						.setHeader(JsonHeaders.TYPE_ID,
								"org.springframework.context.support.ClassPathXmlApplicationContext")
						.build();

		assertRejected(transformer, message);
	}

	@Test
	void typeIdHeaderWithArrayOfUntrustedTypeIsRejected() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		Message<?> message =
				MessageBuilder.withPayload("[{\"name\":\"John\"}]")
						.setHeader(JsonHeaders.TYPE_ID, UntrustedPojo[].class.getName())
						.build();

		assertRejected(transformer, message);
	}

	@Test
	void contentTypeIdHeaderFromUntrustedPackageIsRejected() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		Message<?> message =
				MessageBuilder.withPayload("[{\"name\":\"John\"}]")
						.setHeader(JsonHeaders.TYPE_ID, "java.util.ArrayList")
						.setHeader(JsonHeaders.CONTENT_TYPE_ID, UntrustedPojo.class.getName())
						.build();

		assertRejected(transformer, message);
	}

	@Test
	void keyTypeIdHeaderFromUntrustedPackageIsRejected() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		Message<?> message =
				MessageBuilder.withPayload("{\"John\":\"Doe\"}")
						.setHeader(JsonHeaders.TYPE_ID, "java.util.HashMap")
						.setHeader(JsonHeaders.CONTENT_TYPE_ID, "java.lang.String")
						.setHeader(JsonHeaders.KEY_TYPE_ID, UntrustedPojo.class.getName())
						.build();

		assertRejected(transformer, message);
	}

	@Test
	void resolvableTypeHeaderFromUntrustedPackageIsRejected() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		Message<?> message =
				MessageBuilder.withPayload("{\"name\":\"John\"}")
						.setHeader(JsonHeaders.RESOLVABLE_TYPE, ResolvableType.forClass(UntrustedPojo.class))
						.build();

		assertRejected(transformer, message);
	}

	@Test
	void typeIdHeaderFromDefaultTrustedPackagesIsAccepted() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		Message<?> message =
				MessageBuilder.withPayload("[\"foo\",\"bar\"]")
						.setHeader(JsonHeaders.TYPE_ID, "java.util.ArrayList")
						.setHeader(JsonHeaders.CONTENT_TYPE_ID, "java.lang.String")
						.build();

		Message<?> result = transformer.transform(message);

		assertThat(result.getPayload()).isInstanceOf(List.class);
		assertThat((List<?>) result.getPayload()).containsExactly("foo", "bar");
		assertThat(result.getHeaders())
				.doesNotContainKeys(JsonHeaders.TYPE_ID, JsonHeaders.CONTENT_TYPE_ID);
	}

	@Test
	void typeIdHeaderIsAcceptedWhenItsPackageIsTrusted() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		transformer.setTrustedPackages(getClass().getPackage().getName());
		Message<?> message =
				MessageBuilder.withPayload("{\"name\":\"John\"}")
						.setHeader(JsonHeaders.TYPE_ID, UntrustedPojo.class.getName())
						.build();

		Message<?> result = transformer.transform(message);

		assertThat(result.getPayload())
				.isInstanceOfSatisfying(UntrustedPojo.class,
						(pojo) -> assertThat(pojo.getName()).isEqualTo("John"));
	}

	@Test
	void typeIdHeaderIsAcceptedWhenAllPackagesAreTrusted() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		transformer.setTrustedPackages("*");
		Message<?> message =
				MessageBuilder.withPayload("{\"John\":{\"name\":\"Doe\"}}")
						.setHeader(JsonHeaders.TYPE_ID, "java.util.HashMap")
						.setHeader(JsonHeaders.CONTENT_TYPE_ID, UntrustedPojo.class.getName())
						.setHeader(JsonHeaders.KEY_TYPE_ID, "java.lang.String")
						.build();

		Message<?> result = transformer.transform(message);

		assertThat(result.getPayload()).isInstanceOf(Map.class);
		assertThat(((Map<?, ?>) result.getPayload()).get("John"))
				.isInstanceOfSatisfying(UntrustedPojo.class,
						(pojo) -> assertThat(pojo.getName()).isEqualTo("Doe"));
	}

	@Test
	void selfReferencingTypeVariableDoesNotRecurseEndlessly() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer();
		transformer.setTrustedPackages(getClass().getPackage().getName());
		Message<?> message =
				MessageBuilder.withPayload("{\"name\":\"John\"}")
						.setHeader(JsonHeaders.TYPE_ID, SelfReferencingPojo.class.getName())
						.build();

		Message<?> result = transformer.transform(message);

		assertThat(result.getPayload())
				.isInstanceOfSatisfying(SelfReferencingPojo.class,
						(pojo) -> assertThat(pojo.getName()).isEqualTo("John"));
	}

	@Test
	void explicitlyConfiguredTargetTypeIsNotRestricted() {
		JsonToObjectTransformer transformer = new JsonToObjectTransformer(UntrustedPojo.class);
		Message<?> result = transformer.transform(new GenericMessage<>("{\"name\":\"John\"}"));

		assertThat(result.getPayload())
				.isInstanceOfSatisfying(UntrustedPojo.class,
						(pojo) -> assertThat(pojo.getName()).isEqualTo("John"));
	}

	private static void assertRejected(JsonToObjectTransformer transformer, Message<?> message) {
		Throwable thrown = catchThrowable(() -> transformer.transform(message));

		assertThat(thrown).isInstanceOf(MessageTransformationException.class);
		assertThat(thrown.getCause())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("is not in the trusted packages");
	}

	/**
	 * A POJO whose package ({@code org.springframework.integration.json}) is not part of the
	 * default trusted packages, standing in for an attacker-chosen deserialization target.
	 */
	public static class UntrustedPojo {

		private String name;

		public String getName() {
			return this.name;
		}

		public void setName(String name) {
			this.name = name;
		}

	}

	/**
	 * A POJO with a self-referencing type variable bound, like {@code E extends Enum<E>}.
	 * @param <T> the self type.
	 */
	public static class SelfReferencingPojo<T extends SelfReferencingPojo<T>> {

		private String name;

		public String getName() {
			return this.name;
		}

		public void setName(String name) {
			this.name = name;
		}

	}

}
